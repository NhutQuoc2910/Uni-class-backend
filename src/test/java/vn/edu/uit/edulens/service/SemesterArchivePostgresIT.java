package vn.edu.uit.edulens.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.uit.edulens.dto.request.AttendanceLocationRequest;
import vn.edu.uit.edulens.dto.request.OpenAttendanceSessionRequest;
import vn.edu.uit.edulens.dto.request.admin.AdminClassUpsertRequest;
import vn.edu.uit.edulens.dto.request.admin.AdminSemesterRequest;
import vn.edu.uit.edulens.dto.response.LiveAttendanceSessionResponse;
import vn.edu.uit.edulens.entity.*;
import vn.edu.uit.edulens.entity.enums.*;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.*;
import vn.edu.uit.edulens.security.CustomUserDetails;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static vn.edu.uit.edulens.AdminPrincipalFixture.adminPrincipal;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.jpa.hibernate.ddl-auto=validate", "app.demo.seed-enabled=false", "app.lifecycle.scheduler-enabled=false"
})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SemesterArchivePostgresIT {
    private static final Instant NOW = Instant.parse("2040-06-18T03:00:00Z");
    private static final LocalDate TODAY = NOW.atZone(ScheduleService.SCHOOL_ZONE).toLocalDate();
    private static final String SEMESTERS = "/api/v1/admin/semesters";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        AdminClassArchivePostgresIT.useDisposableDatabase(registry);
    }

    @Autowired MockMvc mvc;
    @Autowired SemesterRepository semesters;
    @Autowired CourseClassRepository classes;
    @Autowired ClassMemberRepository members;
    @Autowired AssignmentRepository assignments;
    @Autowired ClassScheduleRepository schedules;
    @Autowired AttendanceSessionRepository sessions;
    @Autowired AttendanceRecordRepository records;
    @Autowired UserRepository users;
    @Autowired AcademicCodeIssuer academicCodes;
    @Autowired AttendanceService attendance;
    @Autowired ClassEnrollmentService enrollment;
    @Autowired AdminClassManagementService management;
    @Autowired AdminClassArchiveService singleClassArchive;
    @Autowired SemesterService semesterService;
    @Autowired SemesterArchiveService semesterArchive;
    @Autowired ApplicationContext context;
    @Autowired TransactionTemplate transactions;
    @Autowired JdbcTemplate jdbc;
    @MockBean Clock clock;
    @MockBean SimpMessagingTemplate broker;
    @MockBean AttendanceExpiryJob expiry;

    private final AtomicReference<Instant> now = new AtomicReference<>();
    private User lecturer;
    private User student;

    @BeforeEach
    void setUp() {
        now.set(NOW);
        when(clock.instant()).thenAnswer(invocation -> now.get());
        lecturer = account(Role.ROLE_LECTURER);
        student = account(Role.ROLE_STUDENT);
    }

    @Test
    void arrivalAtArchiveCutoffStopsOpeningBeforeSchedulerRuns() {
        var term = term(NOW);
        var course = course(term);
        var request = occurrence(course, TODAY, 9, 11);
        assertThat(enrollment.listOpen(student.getId(), null, term.getId())).isEmpty();
        assertThat(assertThrows(AppException.class,
                () -> attendance.openSession(course.getId(), request, lecturer.getId())).getErrorCode())
                .isEqualTo(ErrorCode.CLASS_ARCHIVED);
        assertThat(sessions.countByCourseClassIdAndStatus(course.getId(), SessionStatus.OPEN)).isZero();
        assertThat(semesters.findById(term.getId()).orElseThrow().getStatus()).isEqualTo(SemesterStatus.ACTIVE);
    }

    @Test
    void archiveClosesSessionFreezesRosterAndPublishesOnlyAfterCommit() throws Exception {
        var term = term(NOW.plusSeconds(3600));
        var course = course(term);
        members.save(ClassMember.builder().courseClass(course).student(student).joinedAt(NOW.minusSeconds(30)).build());
        var live = attendance.openSession(course.getId(), occurrence(course, TODAY, 9, 11), lecturer.getId());
        var subject = "/topic/attendance-sessions/" + live.getSessionId() + "/live";
        now.set(NOW.plusSeconds(60));

        transactions.executeWithoutResult(tx -> {
            try {
                archive(term).andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.archivedClassCount").value(1))
                        .andExpect(jsonPath("$.data.closedSessionCount").value(1));
                verify(broker, never()).convertAndSend(eq(subject), any(Object.class));
            } catch (Exception error) {
                throw new AssertionError(error);
            }
        });

        var stored = sessions.findById(live.getSessionId()).orElseThrow();
        assertThat(stored.getStatus()).isEqualTo(SessionStatus.CLOSED);
        assertThat(stored.getClosedAt()).isEqualTo(now.get());
        assertThat(records.findBySessionIdAndStudentId(stored.getId(), student.getId()).orElseThrow().getStatus())
                .isEqualTo(AttendanceStatus.ABSENT);
        assertThat(semesters.findById(term.getId()).orElseThrow().getArchivedAt()).isEqualTo(now.get());
        verify(broker).convertAndSend(eq(subject), argThat((Object payload) ->
                payload instanceof LiveAttendanceSessionResponse snapshot
                        && "CLOSED".equals(snapshot.getStatus()) && snapshot.getAbsentCount() == 1));
        archive(term).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.archivedClassCount").value(0))
                .andExpect(jsonPath("$.data.closedSessionCount").value(0));
    }

    @Test
    void restoresArchivedSemesterClassAsPrivateButAllowsAttendanceAgain() throws Exception {
        var term = term(NOW.plusSeconds(3600));
        var course = course(term);
        archive(term).andExpect(status().isOk());
        var restored = singleClassArchive.restore(UUID.randomUUID(), course.getId(), null);
        assertThat(restored.visibilityOverride()).isEqualTo(VisibilityOverride.FORCE_PRIVATE);
        assertThat(restored.effectiveVisibility()).isEqualTo(EnrollmentVisibility.PRIVATE);
        assertThat(attendance.openSession(course.getId(), occurrence(course, TODAY, 9, 11), lecturer.getId())
                .getStatus()).isEqualTo("OPEN");
        archive(term).andExpect(status().isOk()).andExpect(jsonPath("$.data.archivedClassCount").value(0));
        assertThat(classes.findById(course.getId()).orElseThrow().getStatus()).isEqualTo(ClassStatus.ACTIVE);

        var ordinary = course(term(NOW.plusSeconds(3600)));
        singleClassArchive.archive(UUID.randomUUID(), ordinary.getId());
        var restoredOrdinary = singleClassArchive.restore(UUID.randomUUID(), ordinary.getId(), null);
        assertThat(restoredOrdinary.visibilityOverride()).isEqualTo(VisibilityOverride.FORCE_PUBLIC);
        assertThat(restoredOrdinary.effectiveVisibility()).isEqualTo(EnrollmentVisibility.PUBLIC);
    }

    @Test
    void archiveSerializesWithOpenSessionAndClassChanges() throws Exception {
        var opensFirst = course(term(NOW.plusSeconds(3600)));
        var openRequest = occurrence(opensFirst, TODAY, 9, 11);
        var opensTerm = semesters.findById(opensFirst.getAcademicSemester().getId()).orElseThrow();
        afterFirstCommits(
                () -> attendance.openSession(opensFirst.getId(), openRequest, lecturer.getId()),
                () -> archive(opensTerm))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.closedSessionCount").value(1));

        var archivesTerm = term(NOW.plusSeconds(3600));
        var archivesFirst = course(archivesTerm);
        var rejectedRequest = occurrence(archivesFirst, TODAY, 9, 11);
        assertThat(afterFirstCommits(() -> archive(archivesTerm).andExpect(status().isOk()),
                () -> error(() -> attendance.openSession(archivesFirst.getId(), rejectedRequest, lecturer.getId()))))
                .isEqualTo(ErrorCode.CLASS_ARCHIVED);

        var createsFirst = term(NOW.plusSeconds(3600));
        afterFirstCommits(() -> management.create(UUID.randomUUID(), classRequest(createsFirst)), () -> archive(createsFirst))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.archivedClassCount").value(1));
        var rejectsCreate = term(NOW.plusSeconds(3600));
        assertThat(afterFirstCommits(() -> archive(rejectsCreate).andExpect(status().isOk()),
                () -> error(() -> management.create(UUID.randomUUID(), classRequest(rejectsCreate)))))
                .isEqualTo(ErrorCode.SEMESTER_ARCHIVED);

        var movesFirst = course(term(NOW.plusSeconds(3600)));
        var destination = term(NOW.plusSeconds(3600));
        afterFirstCommits(() -> management.update(UUID.randomUUID(), movesFirst.getId(), classRequest(destination)),
                () -> archive(destination))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.archivedClassCount").value(1));
        assertThat(classes.findById(movesFirst.getId()).orElseThrow().getStatus()).isEqualTo(ClassStatus.ARCHIVED);

        var refusesMove = course(term(NOW.plusSeconds(3600)));
        var archivedTarget = term(NOW.plusSeconds(3600));
        assertThat(afterFirstCommits(() -> archive(archivedTarget).andExpect(status().isOk()),
                () -> error(() -> management.update(UUID.randomUUID(), refusesMove.getId(), classRequest(archivedTarget)))))
                .isEqualTo(ErrorCode.SEMESTER_ARCHIVED);
    }

    @Test
    void schedulerActivatesStartedTermsAndLeavesUnconfiguredTermsTeaching() {
        assertThat(context.getBeansOfType(ClassLifecycleScheduler.class)).isEmpty();
        var starting = term(NOW.plusSeconds(3600));
        starting.setStatus(SemesterStatus.UPCOMING);
        semesters.save(starting);
        var future = term(NOW.plusSeconds(86_400 * 3));
        future.setStatus(SemesterStatus.UPCOMING);
        future.setStartDate(TODAY.plusDays(1));
        semesters.save(future);
        var due = term(NOW);
        var dueClass = course(due);
        var legacy = semesters.save(Semester.builder().name("Legacy " + UUID.randomUUID())
                .status(SemesterStatus.ACTIVE).build());
        var legacyClass = course(legacy);

        new ClassLifecycleScheduler(semesters, semesterService, semesterArchive, clock).sync();

        assertThat(semesters.findById(starting.getId()).orElseThrow().getStatus()).isEqualTo(SemesterStatus.ACTIVE);
        assertThat(semesters.findById(future.getId()).orElseThrow().getStatus()).isEqualTo(SemesterStatus.UPCOMING);
        assertThat(semesters.findById(due.getId()).orElseThrow().getStatus()).isEqualTo(SemesterStatus.ARCHIVED);
        assertThat(classes.findById(dueClass.getId()).orElseThrow().getStatus()).isEqualTo(ClassStatus.ARCHIVED);
        assertThat(semesters.findById(legacy.getId()).orElseThrow().getStatus()).isEqualTo(SemesterStatus.ACTIVE);
        assertThat(attendance.openSession(legacyClass.getId(), occurrence(legacyClass, TODAY, 9, 11), lecturer.getId())
                .getStatus()).isEqualTo("OPEN");
    }

    @Test
    void scheduledArchiveRechecksDeadlineAfterConcurrentSemesterUpdate() throws Exception {
        var term = term(NOW);
        var course = course(term);
        assertThat(semesters.findDueForArchive(NOW)).contains(term.getId());
        var delayed = new AdminSemesterRequest(term.getName(), TODAY, TODAY.plusDays(100),
                term.getEnrollmentOpenAt(), term.getEnrollmentCloseAt(), NOW.plusSeconds(3600));

        var result = afterFirstCommits(() -> semesterService.update(UUID.randomUUID(), term.getId(), delayed),
                () -> semesterArchive.archiveIfDue(term.getId()));
        assertThat(result.archivedClassCount()).isZero();
        assertThat(result.closedSessionCount()).isZero();
        assertThat(semesters.findById(term.getId()).orElseThrow().getArchivedAt()).isNull();
        assertThat(attendance.openSession(course.getId(), occurrence(course, TODAY, 9, 11), lecturer.getId()).getStatus())
                .isEqualTo("OPEN");
    }

    @Test
    void feedsHideArchivedClassesButMembersCanStillReadThem() throws Exception {
        var term = term(NOW.plusSeconds(3600));
        var course = course(term);
        members.save(ClassMember.builder().courseClass(course).student(student).build());
        assignments.save(Assignment.builder().courseClass(course).title("Archived term exercise")
                .deadline(Instant.now().plusSeconds(3600)).build());
        occurrence(course, LocalDate.now(ScheduleService.SCHOOL_ZONE), 8, 10);
        assertFeeds(1);
        archive(term).andExpect(status().isOk());
        assertFeeds(0);
        mvc.perform(get("/api/v1/classes/{id}", course.getId()).with(user(new CustomUserDetails(student))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.assignments.length()").value(1));
        mvc.perform(get("/api/v1/classes").with(user(new CustomUserDetails(student))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].status").value("ARCHIVED"));
    }

    private void assertFeeds(int expected) throws Exception {
        for (var account : new User[]{student, lecturer}) {
            var principal = user(new CustomUserDetails(account));
            mvc.perform(get("/api/v1/home/summary").with(principal))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.courses.length()").value(expected));
            mvc.perform(get("/api/v1/home/today-schedule").with(principal))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(expected));
            mvc.perform(get("/api/v1/home/semester-schedule").with(principal))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.regularSchedules.length()").value(expected));
            mvc.perform(get("/api/v1/notifications").with(principal))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(expected));
        }
        mvc.perform(get("/api/v1/home/upcoming-assignments").with(user(new CustomUserDetails(student))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(expected));
        mvc.perform(get("/api/v1/home/grading-assignments").with(user(new CustomUserDetails(lecturer))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(expected));
    }

    private ResultActions archive(Semester term) throws Exception {
        return mvc.perform(post(SEMESTERS + "/{id}/archive", term.getId()).with(adminPrincipal()));
    }

    private Semester term(Instant cutoff) {
        return semesters.save(Semester.builder().name("Lifecycle " + UUID.randomUUID())
                .startDate(TODAY).endDate(TODAY.plusDays(100)).enrollmentOpenAt(NOW.minusSeconds(3600))
                .enrollmentCloseAt(cutoff).autoArchiveAt(cutoff).status(SemesterStatus.ACTIVE).build());
    }

    private CourseClass course(Semester term) {
        String code = UUID.randomUUID().toString().substring(0, 12);
        return classes.save(CourseClass.builder().code(code).name("Lifecycle class")
                .inviteCode(code).lecturer(lecturer).academicSemester(term).semester(term.getName())
                .visibilityOverride(VisibilityOverride.FORCE_PUBLIC).build());
    }

    private AdminClassUpsertRequest classRequest(Semester term) {
        return new AdminClassUpsertRequest("LIFECYCLE", "Lifecycle class", term.getId(), lecturer.getId(),
                null, 20, null, null, VisibilityOverride.FORCE_PUBLIC);
    }

    private OpenAttendanceSessionRequest occurrence(CourseClass course, LocalDate date, int from, int to) {
        var schedule = schedules.save(ClassSchedule.builder().courseClass(course).dayOfWeek(date.getDayOfWeek().getValue())
                .startDate(date).endDate(date).startTime(LocalTime.of(from, 0)).endTime(LocalTime.of(to, 0)).build());
        return new OpenAttendanceSessionRequest("schedule/" + schedule.getId() + "/" + date,
                new AttendanceLocationRequest(10.87, 106.80, 5.0, false, 0L));
    }

    private User account(Role role) {
        return transactions.execute(tx -> {
            var account = User.builder().email(UUID.randomUUID() + "@semester-lifecycle.example.test")
                    .fullName("Lifecycle test").passwordHash("fixture").role(role).build();
            academicCodes.issue(account, role == Role.ROLE_STUDENT ? "major-information-systems" : "faculty-information-systems",
                    Instant.parse("2093-01-01T00:00:00Z"));
            return users.save(account);
        });
    }

    private ErrorCode error(Runnable command) {
        return assertThrows(AppException.class, command::run).getErrorCode();
    }

    private <T> T afterFirstCommits(CheckedRunnable first, Callable<T> second) throws Exception {
        try (var executor = Executors.newSingleThreadExecutor()) {
            var result = transactions.execute(tx -> {
                try {
                    first.run();
                    int blocker = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
                    var started = new CountDownLatch(1);
                    var waiting = executor.submit(() -> {
                        started.countDown();
                        return second.call();
                    });
                    assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                    while (!waiting.isDone() && System.nanoTime() < deadline) {
                        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                                select exists (
                                    select 1 from (select distinct pid from pg_locks where not granted) waiting
                                    where ? = any(pg_blocking_pids(waiting.pid))
                                )
                                """, Boolean.class, blocker))) {
                            return waiting;
                        }
                        Thread.sleep(20);
                    }
                    throw new AssertionError("The second operation did not wait for the PostgreSQL lock");
                } catch (Exception error) {
                    throw new AssertionError(error);
                }
            });
            return result.get(10, TimeUnit.SECONDS);
        }
    }

    private interface CheckedRunnable {
        void run() throws Exception;
    }
}
