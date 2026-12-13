package vn.edu.uit.edulens.service;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.test.context.support.TestPropertySourceUtils;
import vn.edu.uit.edulens.config.LifecycleClockConfig;
import vn.edu.uit.edulens.repository.SemesterRepository;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

import static org.mockito.Mockito.*;

class ClassLifecycleSchedulerTest {
    @Test
    void usesSchoolDateAndContinuesWhenOneSemesterFails() {
        Instant now = Instant.parse("2040-06-17T18:00:00Z");
        var terms = mock(SemesterRepository.class);
        var catalog = mock(SemesterService.class);
        var archive = mock(SemesterArchiveService.class);
        UUID failed = UUID.randomUUID();
        UUID due = UUID.randomUUID();
        UUID starting = UUID.randomUUID();
        when(terms.findDueForArchive(now)).thenReturn(List.of(failed, due));
        when(terms.findStartingBeforeArchive(LocalDate.of(2040, 6, 18), now)).thenReturn(List.of(starting));
        when(archive.archiveIfDue(failed)).thenThrow(new IllegalStateException("failed fixture"));

        new ClassLifecycleScheduler(terms, catalog, archive, Clock.fixed(now, ZoneOffset.UTC)).sync();

        var order = inOrder(archive, catalog);
        order.verify(archive).archiveIfDue(failed);
        order.verify(archive).archiveIfDue(due);
        order.verify(catalog).activateIfStarted(starting);
    }
    @Test
    void scheduledArchiveRunsOutsideTheDefaultAttendanceExecutor() throws Exception {
        var terms = mock(SemesterRepository.class);
        var archive = mock(SemesterArchiveService.class);
        UUID due = UUID.randomUUID();
        var executingThread = new CompletableFuture<String>();
        when(terms.findDueForArchive(any())).thenReturn(List.of(due));
        when(archive.archiveIfDue(due)).thenAnswer(call -> {
            executingThread.complete(Thread.currentThread().getName());
            return null;
        });

        try (var context = new AnnotationConfigApplicationContext()) {
            TestPropertySourceUtils.addInlinedPropertiesToEnvironment(context, "app.lifecycle.sync-interval-ms=25");
            context.registerBean("taskScheduler", ThreadPoolTaskScheduler.class, () -> {
                var scheduler = new ThreadPoolTaskScheduler();
                scheduler.setThreadNamePrefix("attendance-test-");
                return scheduler;
            });
            context.registerBean(SemesterRepository.class, () -> terms);
            context.registerBean(SemesterArchiveService.class, () -> archive);
            context.registerBean(SemesterService.class, () -> mock(SemesterService.class));
            context.register(Scheduling.class, LifecycleClockConfig.class, ClassLifecycleScheduler.class);
            context.refresh();

            assertThat(executingThread.get(5, TimeUnit.SECONDS)).startsWith("uniclass-semester-lifecycle-");
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    @EnableScheduling
    static class Scheduling {}

}
