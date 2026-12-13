package vn.edu.uit.edulens.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;
import vn.edu.uit.edulens.dto.response.NotificationItemResponse;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class NotificationEventStore {
    private static final String ACCESS = """
            exists (
                select 1 from users u join classes c on c.id = n.class_id
                where u.email = n.recipient and u.status = 'ACTIVE' and c.status = 'ACTIVE'
                and (
                    (u.role = 'ROLE_LECTURER' and c.lecturer_id = u.id)
                    or (u.role = 'ROLE_STUDENT' and exists (
                        select 1 from class_members m where m.class_id = c.id and m.student_id = u.id
                    ))
                )
            )
            """;

    private static final String GRADE_SOURCE = """
            (n.category <> 'GRADE' or exists (
                select 1 from submissions s
                join assignments a on a.id = s.assignment_id
                join users u on u.id = s.student_id
                where n.legacy_id = 'grade-' || s.id and s.score is not null
                  and a.class_id = n.class_id and u.email = n.recipient
            ))
            """;

    private static final String MATERIAL_SOURCE = """
            (n.legacy_id is null or n.legacy_id not like 'mat-%' or exists (
                select 1 from materials m where n.legacy_id = 'mat-' || m.id and m.class_id = n.class_id
            ))
            """;

    private final JdbcTemplate jdbc;

    public record StoredNotification(NotificationItemResponse item, String legacyId) {}

    public record PendingIntent(UUID id, String recipient, UUID classId, String title, String body,
                                String category, String legacyId, Instant createdAt, boolean queueEmail) {}

    public record PendingEmail(UUID id, String recipient, int attempts, String title, String body, String classLabel, String fullName, String studentCode) {}

    public void enqueue(List<String> recipients, UUID classId, String title, String body, String category,
                        String legacyId, Instant createdAt, boolean queueEmail) {
        jdbc.execute((ConnectionCallback<Void>) connection -> {
            // Keep the intent atomic with successful business writes, but undo a queue-only SQL error.
            var savepoint = connection.setSavepoint();
            try {
                jdbc.update("""
                        insert into notification_intent
                            (id, recipient, class_id, title, body, category, legacy_id, created_at, queue_email)
                        select gen_random_uuid(), recipient, ?, ?, ?, ?, ?, ?, ?
                        from unnest(?::text[]) as audience(recipient)
                        """, classId, title, body, category, legacyId, Timestamp.from(createdAt), queueEmail,
                        new SqlArrayValue("text", recipients.toArray()));
            } catch (DataAccessException error) {
                connection.rollback(savepoint);
                connection.releaseSavepoint(savepoint);
                throw error;
            }
            connection.releaseSavepoint(savepoint);
            return null;
        });
    }

    public List<UUID> pendingIntentIds() {
        return jdbc.queryForList("""
                select id from notification_intent
                where next_attempt <= now()
                order by next_attempt, id limit 200
                """, UUID.class);
    }

    public Optional<PendingIntent> lockIntent(UUID id) {
        return jdbc.query("""
                select id, recipient, class_id, title, body, category, legacy_id, created_at, queue_email
                from notification_intent where id = ? and next_attempt <= now()
                for update skip locked
                """, (rs, row) -> new PendingIntent(rs.getObject("id", UUID.class), rs.getString("recipient"),
                rs.getObject("class_id", UUID.class), rs.getString("title"), rs.getString("body"),
                rs.getString("category"), rs.getString("legacy_id"), rs.getTimestamp("created_at").toInstant(),
                rs.getBoolean("queue_email")), id).stream().findFirst();
    }

    public void finishIntent(UUID id) {
        jdbc.update("delete from notification_intent where id = ?", id);
    }

    public void releaseDeadlineClaim(UUID assignmentId, String recipient) {
        jdbc.update("""
                delete from notification_deadline_claims claim using users u
                where claim.assignment_id = ? and claim.student_id = u.id and u.email = ?
                """, assignmentId, recipient);
    }

    public void deferIntent(UUID id) {
        jdbc.update("update notification_intent set next_attempt = now() + interval '30 seconds' where id = ?", id);
    }

    public boolean canReceive(UUID classId, String recipient) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select " + ACCESS + " from (values (?::uuid, ?::varchar)) n(class_id, recipient)",
                Boolean.class, classId, recipient));
    }

    public boolean mayMaterialize(UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from notification_intent n where n.id = ? and "
                        + ACCESS + " and " + GRADE_SOURCE + " and " + MATERIAL_SOURCE + ")", Boolean.class, id));
    }

    public void insert(UUID id, String recipient, UUID classId, String title, String body, String category,
                       String legacyId, Instant createdAt, boolean queueEmail) {
        Timestamp now = Timestamp.from(createdAt);
        jdbc.update("""
                insert into notification_event
                    (id, recipient, class_id, title, body, category, legacy_id, created_at,
                     unread, email_status, attempts, next_attempt)
                values (?, ?, ?, ?, ?, ?, ?, ?, true, ?, 0, ?)
                """, id, recipient, classId, title, body, category, legacyId, now,
                queueEmail ? "PENDING" : "NOT_REQUESTED", now);
    }

    public List<StoredNotification> listFor(String recipient) {
        return jdbc.query("""
                select n.id, n.title, n.body, c.code, n.created_at, n.category, n.unread, n.legacy_id
                from notification_event n join classes c on c.id = n.class_id
                where n.recipient = ? and
                """ + ACCESS + " and " + GRADE_SOURCE + " and " + MATERIAL_SOURCE + " order by n.created_at desc, n.id desc",
                (rs, rowNum) -> new StoredNotification(new NotificationItemResponse(
                        "evt-" + rs.getObject("id", UUID.class), rs.getString("title"), rs.getString("body"),
                        rs.getString("code"), rs.getTimestamp("created_at").toInstant().toString(),
                        rs.getString("category"), rs.getBoolean("unread")
                ), rs.getString("legacy_id")), recipient);
    }

    public boolean markRead(UUID id, String recipient, boolean unread) {
        return jdbc.update("update notification_event n set unread = ? where n.id = ? and n.recipient = ? and "
                + ACCESS + " and " + GRADE_SOURCE + " and " + MATERIAL_SOURCE, unread, id, recipient) > 0;
    }

    public Optional<PendingEmail> lockNextPendingEmail() {
        return jdbc.query("""
                select n.id, n.recipient, n.attempts,
                       case when n.category='GRADE' and a.title is not null then 'Có điểm mới: ' || a.title else n.title end as title,
                       case when n.category='GRADE' and a.title is not null then 'Giảng viên vừa công bố điểm bài tập: ' || a.title || '.' else n.body end as body,
                       c.code || ' - ' || c.name as class_label, u.full_name, u.student_id
                from notification_event n join classes c on c.id=n.class_id
                left join users u on u.email=n.recipient
                left join submissions s on n.category='GRADE' and n.legacy_id='grade-' || s.id
                left join assignments a on a.id=s.assignment_id
                where n.email_status = 'PENDING' and n.next_attempt <= now()
                order by n.next_attempt, n.id limit 1 for update of n skip locked
                """, (rs, rowNum) -> new PendingEmail(rs.getObject("id", UUID.class),
                rs.getString("recipient"), rs.getInt("attempts"), rs.getString("title"), rs.getString("body"),
                rs.getString("class_label"), rs.getString("full_name"), rs.getString("student_id"))).stream().findFirst();
    }

    public boolean maySendEmail(UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from notification_event n where n.id = ? and
                """ + ACCESS + " and " + GRADE_SOURCE + " and " + MATERIAL_SOURCE + """
                  and (n.legacy_id is null or n.legacy_id not like 'att-%' or exists (
                    select 1 from attendance_sessions s
                    where n.legacy_id = 'att-' || s.id and s.class_id = n.class_id
                    and s.status = 'OPEN' and s.scheduled_end_at > now()
                    and not exists (
                        select 1 from attendance_records r join users u on u.id = r.student_id
                        where r.session_id = s.id and u.email = n.recipient and r.status = 'PRESENT'
                    )
                  ))
                  and (n.legacy_id is null or n.legacy_id not like 'urgent-%' or exists (
                    select 1 from assignments a
                    where n.legacy_id = 'urgent-' || a.id and a.class_id = n.class_id and a.deadline > now()
                    and not exists (
                        select 1 from submissions s join users u on u.id = s.student_id
                        where s.assignment_id = a.id and u.email = n.recipient
                    )
                  ))
                )
                """, Boolean.class, id));
    }

    public void updateEmail(UUID id, String status, int attempts, int delaySeconds) {
        jdbc.update("""
                update notification_event
                set email_status = ?, attempts = ?, next_attempt = now() + (? * interval '1 second')
                where id = ?
                """, status, attempts, delaySeconds, id);
    }
}
