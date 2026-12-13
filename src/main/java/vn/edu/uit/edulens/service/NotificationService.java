package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import vn.edu.uit.edulens.repository.NotificationEventStore;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationService {
    public static final String USER_DESTINATION = "/queue/notifications";

    private final SimpMessagingTemplate messagingTemplate;
    private final ClassMemberRepository classMemberRepository;
    private final NotificationEventStore events;
    private final PlatformTransactionManager transactions;

    @Value("${app.notifications.email-enabled:false}")
    private boolean emailEnabled;

    public void notifyClassStudents(UUID classId, String title, String body, Map<String, String> data) {
        notifyAfterCommit(classId, title, body, data,
                () -> classMemberRepository.findStudentEmailsByCourseClassId(classId));
    }

    public void notifyUser(String recipient, UUID classId, String title, String body, Map<String, String> data) {
        if (recipient == null || recipient.isBlank()) return;
        notifyAfterCommit(classId, title, body, data, () -> List.of(recipient));
    }

    void storeClaimedReminder(String recipient, UUID classId, String title, String body, Map<String, String> data) {
        // A reminder claim and its event commit together, so a failed insert can be retried.
        var event = store(recipient, classId, title, body, data);
        if (event != null) afterCommit(() -> publish(event));
    }

    private void notifyAfterCommit(UUID classId, String title, String body, Map<String, String> data,
                                   Supplier<List<String>> recipients) {
        if (classId == null) return;
        Map<String, String> payload = data == null ? Map.of() : new HashMap<>(data);
        afterCommit(() -> {
            try {
                // Persistence errors are isolated from the already committed class operation.
                var transaction = new TransactionTemplate(transactions);
                transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
                List<Delivery> deliveries = transaction.execute(status -> recipients.get().stream()
                        .distinct()
                        .map(recipient -> store(recipient, classId, title, body, payload))
                        .filter(java.util.Objects::nonNull)
                        .toList());
                if (deliveries != null) deliveries.forEach(this::publish);
            } catch (RuntimeException error) {
                log.warn("Could not persist notifications for class {}", classId, error);
            }
        });
    }

    private Delivery store(String recipient, UUID classId, String title, String body, Map<String, String> data) {
        if (recipient == null || recipient.isBlank() || !events.canReceive(classId, recipient)) return null;
        String type = data.getOrDefault("type", "GENERAL");
        String category = switch (type) {
            case "NEW_ASSIGNMENT" -> "ASSIGNMENT";
            case "GRADE" -> "GRADE";
            case "URGENT_ANNOUNCEMENT", "ATTENDANCE_SESSION_OPEN", "DEADLINE_REMINDER" -> "URGENT";
            default -> "GENERAL";
        };
        String legacyId = switch (type) {
            case "NEW_ASSIGNMENT" -> reference("assign-", data.get("assignmentId"));
            case "DEADLINE_REMINDER" -> reference("urgent-", data.get("assignmentId"));
            case "ANNOUNCEMENT", "URGENT_ANNOUNCEMENT" -> reference("mat-", data.get("materialId"));
            case "ATTENDANCE_SESSION_OPEN" -> reference("att-", data.get("sessionId"));
            case "GRADE" -> reference("grade-", data.get("submissionId"));
            default -> null;
        };
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        String eventTitle = title == null ? "UniClass" : title;
        String eventBody = body == null ? "" : body;
        events.insert(id, recipient, classId, eventTitle, eventBody, category, legacyId, now, emailEnabled);
        return new Delivery(recipient, Map.of("id", "evt-" + id, "classId", classId.toString(),
                "title", eventTitle, "body", eventBody, "createdAt", now.toString(), "data", data));
    }

    private static String reference(String prefix, String id) {
        return id == null ? null : prefix + id;
    }

    private void publish(Delivery delivery) {
        try {
            messagingTemplate.convertAndSendToUser(delivery.recipient(), USER_DESTINATION, delivery.payload());
        } catch (RuntimeException error) {
            log.warn("Failed to publish a notification to STOMP", error);
        }
    }

    private void afterCommit(Runnable action) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                action.run();
            }
        });
    }

    private record Delivery(String recipient, Map<String, Object> payload) {}
}
