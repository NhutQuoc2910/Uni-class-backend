package vn.edu.uit.edulens.service;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
@Service @RequiredArgsConstructor
public class DeadlineReminderService {
    private final JdbcTemplate jdbc;
    private final NotificationService notifications;
    @Scheduled(fixedDelay = 300000, initialDelay = 60000, scheduler = "deadlineReminderTaskScheduler")
    @Transactional
    public void remind() {
        jdbc.query("""
            select a.id, a.class_id, a.title, a.deadline, u.id as student_id, u.email
            from assignments a join class_members m on m.class_id=a.class_id
            join users u on u.id=m.student_id join classes c on c.id=a.class_id
            where a.deadline > now() and a.deadline <= now() + interval '72 hours'
            and c.status='ACTIVE' and u.status='ACTIVE' and u.role='ROLE_STUDENT'
            and not exists (select 1 from submissions s where s.assignment_id=a.id and s.student_id=u.id)
            and not exists (select 1 from notification_deadline_claims existing
                            where existing.assignment_id=a.id and existing.student_id=u.id)
            for share of c, a, m, u skip locked
            """, rs -> {
            UUID assignment=rs.getObject("id",UUID.class), student=rs.getObject("student_id",UUID.class);
            int claimed=jdbc.update("insert into notification_deadline_claims(assignment_id,student_id) values (?,?) on conflict do nothing",assignment,student);
            if (claimed == 0) return;
            boolean queued = notifications.notifyUser(rs.getString("email"), rs.getObject("class_id", UUID.class),
                    "Sắp hết hạn: " + rs.getString("title"), "Hạn nộp: " + rs.getTimestamp("deadline").toInstant().atZone(ScheduleService.SCHOOL_ZONE).format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")) + " (giờ Việt Nam)",
                    Map.of("type", "DEADLINE_REMINDER", "assignmentId", assignment.toString()));
            if (!queued) {
                jdbc.update("delete from notification_deadline_claims where assignment_id = ? and student_id = ?",
                        assignment, student);
            }
        });
    }
}
