package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import vn.edu.uit.edulens.repository.NotificationEventStore;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class NotificationService {
    public static final String USER_DESTINATION = "/queue/notifications";
    static final String DEADLINE_PREFIX = "urgent-";
    static final Map<String, String> REFRESH_SIGNAL = Map.of("type", "NOTIFICATIONS_UPDATED");

    private final ClassMemberRepository classMembers;
    private final NotificationEventStore events;

    @Value("${app.notifications.email-enabled:false}")
    private boolean emailEnabled;

    @Transactional
    public void notifyClassStudents(UUID classId, String title, String body, Map<String, String> data) {
        if (classId == null) return;
        enqueue(classId, title, body, data, classMembers.findStudentEmailsByCourseClassId(classId));
    }

    @Transactional
    public void notifyUser(String recipient, UUID classId, String title, String body, Map<String, String> data) {
        if (classId == null || recipient == null || recipient.isBlank()) return;
        enqueue(classId, title, body, data, List.of(recipient));
    }

    private void enqueue(UUID classId, String title, String body, Map<String, String> data, List<String> recipients) {
        if (recipients.isEmpty()) return;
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
            case "ANNOUNCEMENT", "URGENT_ANNOUNCEMENT" -> reference("mat-", payload.get("materialId"));
            case "ATTENDANCE_SESSION_OPEN" -> reference("att-", payload.get("sessionId"));
            case "GRADE" -> reference("grade-", payload.get("submissionId"));
            default -> null;
        };
        events.enqueue(recipients, classId, title == null ? "UniClass" : title, body == null ? "" : body,
                category, legacyId, Instant.now(), emailEnabled);
    }

    private static String reference(String prefix, String id) {
        return id == null ? null : prefix + id;
    }
}
