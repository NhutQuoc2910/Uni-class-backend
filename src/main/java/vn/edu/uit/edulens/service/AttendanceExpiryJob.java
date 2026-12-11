package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import vn.edu.uit.edulens.entity.enums.SessionStatus;
import vn.edu.uit.edulens.repository.AttendanceSessionRepository;

import java.time.Instant;
import java.util.UUID;

@Slf4j
@Component
@EnableScheduling
@RequiredArgsConstructor
class AttendanceExpiryJob {
    private final AttendanceSessionRepository sessions;
    private final AttendanceService attendance;

    @Scheduled(fixedDelay = 5_000)
    public void closeDueSessions() {
        for (UUID id : sessions.findDueIds(SessionStatus.OPEN, Instant.now(), PageRequest.of(0, 100))) {
            try {
                attendance.closeExpiredSession(id);
            } catch (RuntimeException error) {
                log.warn("Could not close expired attendance session {}", id, error);
            }
        }
    }
}
