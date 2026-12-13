package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import vn.edu.uit.edulens.repository.SemesterRepository;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.lifecycle.scheduler-enabled", havingValue = "true", matchIfMissing = true)
class ClassLifecycleScheduler {
    private final SemesterRepository semesters;
    private final SemesterService catalog;
    private final SemesterArchiveService archive;
    private final Clock clock;

    @Scheduled(fixedDelayString = "${app.lifecycle.sync-interval-ms:300000}",
            initialDelayString = "${app.lifecycle.sync-interval-ms:300000}",
            scheduler = "semesterLifecycleTaskScheduler")
    void sync() {
        Instant now = clock.instant();
        for (var id : semesters.findDueForArchive(now)) {
            try {
                archive.archiveIfDue(id);
            } catch (RuntimeException error) {
                log.error("Unable to archive semester {}", id, error);
            }
        }
        LocalDate today = now.atZone(ScheduleService.SCHOOL_ZONE).toLocalDate();
        for (var id : semesters.findStartingBeforeArchive(today, now)) {
            try {
                catalog.activateIfStarted(id);
            } catch (RuntimeException error) {
                log.error("Unable to activate semester {}", id, error);
            }
        }
    }
}
