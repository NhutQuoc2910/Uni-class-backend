package vn.edu.uit.edulens.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;
import vn.edu.uit.edulens.dto.response.NotificationItemResponse;
import vn.edu.uit.edulens.dto.response.NotificationTarget;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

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

    private static final String ENROLLMENT_SOURCE = """
            (n.legacy_id is null or n.legacy_id not like 'join-%' or exists (
                select 1 from class_members m join users u on u.id = m.student_id
                where n.legacy_id = 'join-' || m.id and m.class_id = n.class_id and u.email = n.recipient
            ))
            """;
    private static final String ASSIGNMENT_SOURCE = """
            (n.legacy_id is null or (
                n.legacy_id not like 'assign-%' and n.legacy_id not like 'urgent-%'
                and n.legacy_id not like 'submission-%'
            ) or exists (
                select 1 from assignments a where a.class_id = n.class_id
                and n.legacy_id in ('assign-' || a.id, 'urgent-' || a.id, 'submission-' || a.id)
            ))
            """;
    private static final String ELIGIBLE = ACCESS + " and " + GRADE_SOURCE + " and "
            + MATERIAL_SOURCE + " and " + ENROLLMENT_SOURCE + " and " + ASSIGNMENT_SOURCE;

    private final JdbcTemplate jdbc;

    public void deleteForClass(UUID classId) {
        jdbc.update("delete from notification_intent where class_id = ?", classId);
        jdbc.update("delete from notification_event where class_id = ?", classId);
    }

    public void deleteForSources(UUID classId, List<String> references) {
        var sources = new SqlArrayValue("text", references.toArray());
        jdbc.update("delete from notification_intent where class_id = ? and legacy_id = any (?)", classId, sources);
        jdbc.update("delete from notification_event where class_id = ? and legacy_id = any (?)",
                classId, new SqlArrayValue("text", references.toArray()));
    }

    public void deleteForAccount(UUID userId, String email) {
        String affected = """
                where recipient = ? or legacy_id in (
                    select 'grade-' || id from submissions where student_id = ?
                    union all
                    select 'join-' || id from class_members where student_id = ?
                )
                """;
        jdbc.update("delete from notification_intent " + affected, email, userId, userId);
        jdbc.update("delete from notification_event " + affected, email, userId, userId);
    }

    public record StoredNotification(NotificationItemResponse item, String legacyId) {}

    public record PendingIntent(UUID id, String recipient, UUID classId, String title, String body,
                                String category, String legacyId, Instant createdAt, boolean queueEmail) {}

    public record PendingEmail(UUID id, UUID classId, String recipient, int attempts) {}

    public record EmailDetails(String title, String body, String classLabel, String fullName, String studentCode) {}

    public void enqueue(List<String> recipients, UUID classId, String title, String body, String category,
                        String legacyId, Instant createdAt, boolean queueEmail) {
        withSavepoint(() -> jdbc.update("""
                insert into notification_intent
                    (id, recipient, class_id, title, body, category, legacy_id, created_at, queue_email)
                select gen_random_uuid(), recipient, ?, ?, ?, ?, ?, ?, ?
                from unnest(?::text[]) as audience(recipient)
                """, classId, title, body, category, legacyId, Timestamp.from(createdAt), queueEmail,
                new SqlArrayValue("text", recipients.toArray())));
    }

    public void enqueueClassStudents(UUID classId, String title, String body, String category,
                                     String legacyId, Instant createdAt, boolean queueEmail) {
        withSavepoint(() -> jdbc.update("""
                insert into notification_intent
                    (id, recipient, class_id, title, body, category, legacy_id, created_at, queue_email)
                select gen_random_uuid(), u.email, m.class_id, ?, ?, ?, ?, ?, ?
                from class_members m join users u on u.id = m.student_id
                join classes c on c.id = m.class_id
                where m.class_id = ? and c.status = 'ACTIVE'
                  and u.role = 'ROLE_STUDENT' and u.status = 'ACTIVE'
                """, title, body, category, legacyId, Timestamp.from(createdAt), queueEmail, classId));
    }

    private <T> T withSavepoint(Supplier<T> operation) {
        return jdbc.execute((ConnectionCallback<T>) connection -> {
            var savepoint = connection.setSavepoint();
            try {
                return operation.get();
            } catch (DataAccessException error) {
                connection.rollback(savepoint);
                throw error;
            } finally {
                connection.releaseSavepoint(savepoint);
            }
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

    public boolean lockEnrollmentForMaterialization(PendingIntent intent) {
        return jdbc.query("""
                select 1 from class_members m join users u on u.id = m.student_id
                where m.class_id = ? and u.email = ? and 'join-' || m.id = ?
                for share of m nowait
                """, (ResultSetExtractor<Boolean>) ResultSet::next, intent.classId(), intent.recipient(), intent.legacyId());
    }

    public boolean mayMaterialize(UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from notification_intent n where n.id = ? and "
                        + ELIGIBLE + ")", Boolean.class, id));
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
                select n.id, n.title, n.body, c.code, n.created_at, n.category, n.unread, n.legacy_id, n.class_id
                from notification_event n join classes c on c.id = n.class_id
                where n.recipient = ? and
                """ + ELIGIBLE + " order by n.created_at desc, n.id desc",
                (rs, rowNum) -> new StoredNotification(new NotificationItemResponse(
                        "evt-" + rs.getObject("id", UUID.class), rs.getString("title"), rs.getString("body"),
                        rs.getString("code"), rs.getTimestamp("created_at").toInstant().toString(),
                        rs.getString("category"), rs.getBoolean("unread"),
                        new NotificationTarget(NotificationTarget.Type.CLASS, rs.getObject("class_id", UUID.class), null)
                ), rs.getString("legacy_id")), recipient);
    }

    public boolean markRead(UUID id, String recipient, boolean unread) {
        return jdbc.update("update notification_event n set unread = ? where n.id = ? and n.recipient = ? and "
                + ELIGIBLE, unread, id, recipient) > 0;
    }

    public Optional<PendingEmail> lockNextPendingEmail() {
        return jdbc.query("""
                select id, class_id, recipient, attempts
                from notification_event
                where email_status = 'PENDING' and next_attempt <= now()
                order by next_attempt, id limit 1 for update skip locked
                """, (rs, row) -> new PendingEmail(rs.getObject("id", UUID.class), rs.getObject("class_id", UUID.class),
                rs.getString("recipient"), rs.getInt("attempts"))).stream().findFirst();
    }

    public boolean lockDetailedEmailAccess(PendingEmail pending) {
        return lockRecipientAndClass(pending.classId(), pending.recipient());
    }

    public boolean lockRecipientAndClass(UUID classId, String recipient) {
        // Roster and material changes take the class write lock. The user lock covers account changes.
        try {
            return withSavepoint(() -> jdbc.query("""
                    select 1 from classes c cross join users u
                    where c.id = ? and u.email = ? for share of c, u nowait
                    """, (ResultSetExtractor<Boolean>) ResultSet::next, classId, recipient));
        } catch (DataAccessException error) {
            if (error.getMostSpecificCause() instanceof SQLException sql && "55P03".equals(sql.getSQLState())) {
                throw new CannotAcquireLockException("Detailed notification email access is being updated", error);
            }
            throw error;
        }
    }

    public EmailDetails loadEmailDetails(UUID id) {
        // Preserve the outbox and access locks so the caller can record backoff on a SQL failure.
        return withSavepoint(() -> jdbc.queryForObject("""
                select case when n.category = 'GRADE' and a.title is not null
                            then 'Có điểm mới: ' || a.title else n.title end as title,
                       case when n.category = 'GRADE' and a.title is not null
                            then 'Giảng viên vừa công bố điểm bài tập: ' || a.title || '.' else n.body end as body,
                       c.code || ' - ' || c.name as class_label, u.full_name, u.student_id
                from notification_event n join classes c on c.id = n.class_id
                join users u on u.email = n.recipient
                left join submissions s on n.category = 'GRADE' and n.legacy_id = 'grade-' || s.id
                left join assignments a on a.id = s.assignment_id
                where n.id = ?
                """, (rs, row) -> new EmailDetails(rs.getString("title"), rs.getString("body"),
                rs.getString("class_label"), rs.getString("full_name"), rs.getString("student_id")), id));
    }

    public boolean maySendEmail(UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from notification_event n where n.id = ? and
                """ + ELIGIBLE + """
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
