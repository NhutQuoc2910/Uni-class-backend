package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.uit.edulens.repository.NotificationEventStore;
import vn.edu.uit.edulens.repository.NotificationEventStore.PendingEmail;

@Service
@Slf4j
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.notifications.email-enabled", havingValue = "true")
public class NotificationOutboxWorker {
    private final NotificationEventStore events;
    private final TransactionTemplate transaction;
    private final EmailService email;

    // Separate opt-in: enabling this also approves detailed mail for eligible queued backlog.
    @org.springframework.beans.factory.annotation.Value("${app.notifications.detailed-email-enabled:false}")
    private boolean detailedEmailEnabled;

    @Scheduled(fixedDelay = 2000, initialDelay = 5000, scheduler = "notificationMailTaskScheduler")
    public void dispatch() {
        for (int i = 0; i < 20; i++) {
            boolean found = Boolean.TRUE.equals(transaction.execute(status -> events.lockNextPendingEmail()
                    .map(this::dispatchPending)
                    .orElse(false)));
            if (!found) break;
        }
    }

    private boolean dispatchPending(PendingEmail pending) {
        if (!events.maySendEmail(pending.id())) {
            events.updateEmail(pending.id(), "CANCELLED", pending.attempts(), 0);
            return true;
        }

        int attempts = pending.attempts() + 1;
        try {
            if (!detailedEmailEnabled) {
                email.sendNotificationEmail(pending.recipient());
            } else {
                String greeting = "Thông báo đến " + pending.fullName()
                        + (pending.studentCode() == null || pending.studentCode().isBlank() ? "" : ", MSSV: " + pending.studentCode());
                email.sendNotificationEmail(pending.recipient(), pending.title(), greeting + "\nLớp: " + pending.classLabel()
                        + "\n\n" + pending.body() + "\n\nVui lòng đăng nhập UniClass để xem chi tiết.");
            }
        } catch (RuntimeException error) {
            log.warn("Notification email attempt {} failed for event {}: {}", attempts, pending.id(),
                    error.getClass().getSimpleName());
            int delay = Math.min(3600, 30 * (1 << Math.min(attempts - 1, 7)));
            events.updateEmail(pending.id(), attempts >= 10 ? "FAILED" : "PENDING", attempts, delay);
            return true;
        }
        events.updateEmail(pending.id(), "SENT", attempts, 0);
        return true;
    }
}
