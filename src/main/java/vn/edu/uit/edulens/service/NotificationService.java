package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.edu.uit.edulens.repository.ClassMemberRepository;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Self-hosted notification delivery over the existing Spring STOMP broker. */
@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationService {
    public static final String USER_DESTINATION = "/queue/notifications";

    private final SimpMessagingTemplate messagingTemplate;
    private final ClassMemberRepository classMemberRepository;

    /**
     * Sends one private STOMP MESSAGE to each student in the class. If called
     * inside a transaction, delivery is deferred until the transaction commits.
     */
    public void notifyClassStudents(UUID classId, String title, String body, Map<String, String> data) {
        if (classId == null) return;
        Runnable delivery = () -> deliverToClass(classId, title, body, data);
        if (TransactionSynchronizationManager.isSynchronizationActive()
                && TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { delivery.run(); }
            });
        } else {
            delivery.run();
        }
    }

    private void deliverToClass(UUID classId, String title, String body, Map<String, String> data) {
        try {
            List<String> recipients = classMemberRepository.findStudentEmailsByCourseClassId(classId);
            if (recipients == null || recipients.isEmpty()) {
                log.debug("No student recipients for class {}", classId);
                return;
            }
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("id", UUID.randomUUID().toString());
            payload.put("classId", classId.toString());
            payload.put("title", title == null ? "UniClass" : title);
            payload.put("body", body == null ? "" : body);
            payload.put("createdAt", Instant.now().toString());
            payload.put("data", data == null ? Map.of() : data);

            int sent = 0;
            for (String email : recipients) {
                if (email == null || email.isBlank()) continue;
                messagingTemplate.convertAndSendToUser(email, USER_DESTINATION, payload);
                sent++;
            }
            log.info("Published UniClass notification for class {} to {} user destinations", classId, sent);
        } catch (Exception ex) {
            // Notification failure must not undo the already-committed business event.
            log.error("Failed to publish STOMP notification for class {}: {}", classId, ex.getMessage(), ex);
        }
    }
}
