package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.repository.NotificationEventStore;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@Slf4j
@RequiredArgsConstructor
public class NotificationService {
    public static final String USER_DESTINATION = "/queue/notifications";
    static final String DEADLINE_PREFIX = "urgent-";
    static final String ENROLLMENT_PREFIX = "join-";
    static final Map<String, String> REFRESH_SIGNAL = Map.of("type", "NOTIFICATIONS_UPDATED");

    public static final String SCHEDULE_REFERENCE = "schedule-";
    public static final String SUBMISSION_REFERENCE = "submission-";

    private final NotificationEventStore events;

    @Value("${app.notifications.email-enabled:false}")
    private boolean emailEnabled;

    @Transactional
    public void notifyClassStudents(UUID classId, String title, String body, Map<String, String> data) {
        if (classId == null) return;
        enqueue(classId, title, body, data, null);
    }

    @Transactional
    public boolean notifyGrade(String recipient, UUID classId, UUID submissionId) {
        return notifyUser(recipient, classId, null, null, Map.of("type", "GRADE", "submissionId", submissionId.toString()));
    }

    @Transactional
    public boolean notifyUser(String recipient, UUID classId, String title, String body, Map<String, String> data) {
        if (classId == null || recipient == null || recipient.isBlank()) return false;
        return enqueue(classId, title, body, data, recipient);
    }

    private boolean enqueue(UUID classId, String title, String body, Map<String, String> data, String recipient) {
        Map<String, String> payload = data == null ? Map.of() : data;
        String type = payload.getOrDefault("type", "GENERAL");
        String category = switch (type) {
            case "NEW_ASSIGNMENT" -> "ASSIGNMENT";
            case "GRADE" -> "GRADE";
            case "URGENT_ANNOUNCEMENT", "ATTENDANCE_SESSION_OPEN", "DEADLINE_REMINDER" -> "URGENT";
            default -> "GENERAL";
        };
        String legacyId = switch (type) {
            case "NEW_ASSIGNMENT" -> reference("assign-", payload.get("assignmentId"));
            case "DEADLINE_REMINDER" -> reference(DEADLINE_PREFIX, payload.get("assignmentId"));
            case "MATERIAL", "ANNOUNCEMENT", "URGENT_ANNOUNCEMENT" -> reference("mat-", payload.get("materialId"));
            case "ATTENDANCE_SESSION_OPEN" -> reference("att-", payload.get("sessionId"));
            case "GRADE" -> reference("grade-", payload.get("submissionId"));
            case "CLASS_JOINED" -> reference(ENROLLMENT_PREFIX, payload.get("membershipId"));
            case "SCHEDULE" -> reference(SCHEDULE_REFERENCE, payload.get("exceptionId"));
            case "SUBMISSION" -> reference(SUBMISSION_REFERENCE, payload.get("assignmentId"));
            default -> null;
        };

        if ("GRADE".equals(type)) {
            title = "Có điểm mới";
            body = "Mở UniClass để xem điểm.";
        }
        try {
            String messageTitle = title == null ? "UniClass" : title;
            String messageBody = body == null ? "" : body;
            Instant createdAt = Instant.now();
            if (recipient == null) {
                events.enqueueClassStudents(classId, messageTitle, messageBody, category, legacyId, createdAt, emailEnabled);
            } else {
                events.enqueue(List.of(recipient), classId, messageTitle, messageBody, category, legacyId, createdAt, emailEnabled);
            }
            return true;
        } catch (DataAccessException error) {
            log.warn("Could not queue {} notification for class {}: {}", category, classId, error.getClass().getSimpleName());
            return false;
        }
    }

    private static String reference(String prefix, String id) {
        return id == null ? null : prefix + id;
    }
}
