package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.uit.edulens.repository.NotificationEventStore;
import vn.edu.uit.edulens.repository.NotificationEventStore.PendingIntent;

import java.util.UUID;

@Service
@Slf4j
@RequiredArgsConstructor
public class NotificationIntentWorker {
    private final NotificationEventStore events;
    private final TransactionTemplate transaction;
    private final SimpMessagingTemplate messages;

    @Scheduled(fixedDelay = 2000, initialDelayString = "${app.notifications.intent-initial-delay-ms:5000}",
            scheduler = "notificationIntentTaskScheduler")
    public void dispatch() {
        for (UUID id : events.pendingIntentIds()) {
            PendingIntent delivery;
            try {
                delivery = transaction.execute(status -> events.lockIntent(id)
                        .map(this::materialize).orElse(null));
            } catch (RuntimeException failure) {
                // The intent has survived rollback and can be retried independently of the original operation.
                log.warn("Notification intent {} could not be materialized: {}", id, failure.getClass().getSimpleName());
                events.deferIntent(id);
                continue;
            }
            if (delivery != null) publish(delivery);
        }
    }

    private PendingIntent materialize(PendingIntent intent) {
        boolean enrollment = intent.legacyId() != null && intent.legacyId().startsWith(NotificationService.ENROLLMENT_PREFIX);
        // Serialize materialization against removal of this specific membership.
        boolean permitted = events.lockRecipientAndClass(intent.classId(), intent.recipient())
                && (!enrollment || events.lockEnrollmentForMaterialization(intent))
                && events.mayMaterialize(intent.id());
        if (permitted) {
            events.insert(intent.id(), intent.recipient(), intent.classId(), intent.title(), intent.body(),
                    intent.category(), intent.legacyId(), intent.createdAt(), intent.queueEmail());
        } else if (intent.legacyId() != null && intent.legacyId().startsWith(NotificationService.DEADLINE_PREFIX)) {
            UUID assignmentId = UUID.fromString(intent.legacyId().substring(NotificationService.DEADLINE_PREFIX.length()));
            events.releaseDeadlineClaim(assignmentId, intent.recipient());
        }
        events.finishIntent(intent.id());
        return permitted ? intent : null;
    }

    private void publish(PendingIntent delivery) {
        try {
            if (events.canReceive(delivery.classId(), delivery.recipient())) {
                // Clients fetch details over REST, which checks current access on every read.
                messages.convertAndSendToUser(delivery.recipient(), NotificationService.USER_DESTINATION,
                        NotificationService.REFRESH_SIGNAL);
            }
        } catch (RuntimeException error) {
            log.warn("Failed to signal notification refresh for event {}: {}", delivery.id(), error.getClass().getSimpleName());
        }
    }
}
