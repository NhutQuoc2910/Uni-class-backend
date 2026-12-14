package vn.edu.uit.edulens.service;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.uit.edulens.dto.request.AttendanceLocationRequest;
import vn.edu.uit.edulens.dto.request.OpenAttendanceSessionRequest;
import vn.edu.uit.edulens.entity.Assignment;
import vn.edu.uit.edulens.entity.ClassSchedule;
import vn.edu.uit.edulens.entity.AttendanceRecord;
import vn.edu.uit.edulens.entity.AttendanceSession;
import vn.edu.uit.edulens.entity.ClassMember;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.Submission;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.AttendanceStatus;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.entity.enums.SessionStatus;
import vn.edu.uit.edulens.entity.enums.UserStatus;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.AssignmentRepository;
import vn.edu.uit.edulens.repository.AttendanceRecordRepository;
import vn.edu.uit.edulens.repository.AttendanceSessionRepository;
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import vn.edu.uit.edulens.repository.ClassScheduleRepository;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.SubmissionRepository;
import vn.edu.uit.edulens.repository.UserRepository;

import vn.edu.uit.edulens.repository.SemesterRepository;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest(properties = {
        "spring.jpa.hibernate.ddl-auto=validate",

        "app.demo.seed-enabled=false"
})
class AdminClassArchivePostgresIT {
    @TestConfiguration
    static class TestTime {
        @Bean
        @Primary
        Clock attendanceClock() {
            return Clock.fixed(Instant.parse("2035-06-18T03:00:00Z"), ScheduleService.SCHOOL_ZONE);
        }
    }

    @DynamicPropertySource
    static void useDisposableDatabase(DynamicPropertyRegistry registry) {
        String url = System.getenv("ADMIN_TEST_DB_URL");
        if (url == null || !url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/uniclass_admin_test")) {
            throw new IllegalStateException("Use the disposable localhost database uniclass_admin_test");
        }
        registry.add("app.lifecycle.scheduler-enabled", () -> false);
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", () -> System.getenv("ADMIN_TEST_DB_USERNAME"));
        registry.add("spring.datasource.password", () -> System.getenv("ADMIN_TEST_DB_PASSWORD"));
    }

    @Autowired private SemesterRepository semesters;
    @Autowired private Clock clock;
    @Autowired private TransactionTemplate transactions;
    @Autowired private AdminClassArchiveService archive;
    @Autowired private ClassEnrollmentService enrollment;
    @Autowired private AttendanceService attendance;
    @Autowired private AdminClassQueryService queries;
    @Autowired private AdminOverviewService overview;
    @Autowired private AdminUserService adminUsers;
    @Autowired private CourseClassRepository classes;
    @Autowired private AttendanceSessionRepository sessions;
    @Autowired private ClassScheduleRepository schedules;
    @Autowired private AttendanceRecordRepository records;
    @Autowired private ClassMemberRepository members;
    @Autowired private UserRepository users;
    @Autowired private AcademicCodeIssuer academicCodes;
    @Autowired private AssignmentRepository assignments;
    @Autowired private SubmissionRepository submissions;

    @Test
    void openAndArchiveCannotLeaveArchivedClassWithNewOpenSession() throws Exception {
        CourseClass opensCourse = newCourse();
        CourseClass archivesCourse = newCourse();
        UUID opensFirst = opensCourse.getId();
        var opensRequest = currentOccurrence(opensCourse);
        UUID opensLecturer = opensCourse.getLecturer().getId();
        UUID archivesFirst = archivesCourse.getId();
        UUID archivesLecturer = archivesCourse.getLecturer().getId();

        assertThat(runConcurrently(() -> attendance.openSession(opensFirst, opensRequest, opensLecturer),
                () -> archive.archive(UUID.randomUUID(), opensFirst))).isEqualTo(ErrorCode.ATTENDANCE_SESSION_OPEN);
        assertThat(classes.findById(opensFirst).orElseThrow().getStatus()).isEqualTo(ClassStatus.ACTIVE);
        assertThat(sessions.countByCourseClassIdAndStatus(opensFirst, SessionStatus.OPEN)).isEqualTo(1);

        assertThat(runConcurrently(() -> archive.archive(UUID.randomUUID(), archivesFirst),
                () -> attendance.openSession(archivesFirst, null, archivesLecturer))).isEqualTo(ErrorCode.CLASS_ARCHIVED);
        assertThat(classes.findById(archivesFirst).orElseThrow().getStatus()).isEqualTo(ClassStatus.ARCHIVED);
        assertThat(sessions.countByCourseClassIdAndStatus(archivesFirst, SessionStatus.OPEN)).isZero();
    }

    @Test
    void concurrentOpensOfTheSameLessonUseOneSession() throws Exception {
        CourseClass course = newCourse();
        var request = currentOccurrence(course);
        UUID lecturerId = course.getLecturer().getId();
        var firstId = new java.util.concurrent.atomic.AtomicReference<UUID>();
        var secondId = new java.util.concurrent.atomic.AtomicReference<UUID>();
        assertThat(runConcurrently(
                () -> firstId.set(attendance.openSession(course.getId(), request, lecturerId).getSessionId()),
                () -> secondId.set(attendance.openSession(course.getId(), request, lecturerId).getSessionId())))
                .isNull();
        assertThat(firstId.get()).isNotNull().isEqualTo(secondId.get());
        assertThat(sessions.findByCourseClassIdOrderByCreatedAtDesc(course.getId())).hasSize(1);
    }

    @Test
    void keepsHistoryAndCountsEligibleAttendanceAndActualFiles() {
        CourseClass course = newCourse();
        CourseClass empty = newCourse();
        Instant firstDate = Instant.parse("2026-11-01T08:00:00Z");
        Instant later = firstDate.plusSeconds(3600);
        User early = newUser(Role.ROLE_STUDENT);
        User late = newUser(Role.ROLE_STUDENT);
        User outside = newUser(Role.ROLE_STUDENT);
        members.save(ClassMember.builder().courseClass(course).student(early).joinedAt(firstDate).build());
        members.save(ClassMember.builder().courseClass(course).student(late).joinedAt(later.minusSeconds(1)).build());
        AttendanceSession first = newSession(course, firstDate, SessionStatus.CLOSED);
        AttendanceSession second = newSession(course, later, SessionStatus.CLOSED);
        AttendanceSession open = newSession(course, later.plusSeconds(3600), SessionStatus.OPEN);
        record(first, early);
        record(second, late);
        record(first, late);
        record(first, outside);
        record(open, early);

        var detail = queries.getClassDetail(course.getId());
        assertThat(detail.memberCount()).isEqualTo(2);
        assertThat(detail.attendance().closedSessionCount()).isEqualTo(2);
        assertThat(detail.attendance().expectedCount()).isEqualTo(3);
        assertThat(detail.attendance().presentCount()).isEqualTo(2);
        assertThat(detail.attendance().attendanceRate()).isEqualTo(66.7);
        assertThat(queries.listAttendance(course.getSemester(), 0, 100).items())
                .contains(detail.attendance());
        assertThat(queries.getClassDetail(empty.getId()).attendance().attendanceRate()).isNull();

        Assignment assignment = assignments.save(Assignment.builder().courseClass(course).title("Bài tập")
                .deadline(later).build());
        long countBefore = overview.getOverview().submissionCount();
        submissions.save(Submission.builder().assignment(assignment).student(early)
                .fileUrl("https://files.example.test/homework.pdf").build());
        submissions.save(Submission.builder().assignment(assignment).student(late)
                .fileUrl("graded-by-lecturer").score(7.0).build());
        assertThat(overview.getOverview().submissionCount()).isEqualTo(countBefore + 1);
        var enrolledStats = submissions.summarizeEnrolledActualSubmissionsByClassIds(
                java.util.List.of(course.getId()), "graded-by-lecturer");
        assertThat(enrolledStats.getEnrolledCount()).isEqualTo(1L);
        assertThat(enrolledStats.getOnTimeCount()).isGreaterThanOrEqualTo(0L);

        attendance.closeSession(open.getId(), course.getLecturer().getId());
        archive.archive(UUID.randomUUID(), course.getId());
        archive.archive(UUID.randomUUID(), course.getId());
        assertThat(records.findBySessionId(first.getId())).hasSize(3);
        assertThat(submissions.findByAssignmentId(assignment.getId())).hasSize(2);
        assertThat(queries.listClasses(" " + course.getCode().toLowerCase() + " ",
                course.getSemester(), ClassStatus.ARCHIVED, 0, 20).items()).hasSize(1);
        assertThat(adminUsers.listUsers(" " + early.getEmail().toUpperCase() + " ",
                Role.ROLE_STUDENT, UserStatus.ACTIVE, 0, 20).items()).hasSize(1);
    }

    @Test
    void concurrentProfileUpdateCannotRestoreLockedAccount() {
        UUID id = newUser(Role.ROLE_STUDENT).getId();
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            transactions.executeWithoutResult(transaction -> {
                User profile = users.findById(id).orElseThrow();
                assertThat(profile.getStatus()).isEqualTo(UserStatus.ACTIVE);
                try {
                    executor.submit(() -> adminUsers.updateStatus(UUID.randomUUID(), id, UserStatus.LOCKED)).get(10, TimeUnit.SECONDS);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(exception);
                } catch (Exception exception) {
                    throw new AssertionError(exception);
                }
                profile.setFullName("Hồ sơ cập nhật cùng lúc");
            });
        } finally {
            executor.shutdownNow();
        }
        User result = users.findById(id).orElseThrow();
        assertThat(result.getFullName()).isEqualTo("Hồ sơ cập nhật cùng lúc");
        assertThat(result.getStatus()).isEqualTo(UserStatus.LOCKED);
    }

    @Test
    void restoreReopensArchivedClassForStudentJoinAndLecturerOpenSession() {
        CourseClass course = newCourse();
        var term = ClassEnrollmentPolicyTest.configuredSemester();
        term.setName("Restore " + UUID.randomUUID().toString().substring(0, 12));
        term.setEnrollmentOpenAt(clock.instant().minusSeconds(3600));
        term.setEnrollmentCloseAt(clock.instant().plusSeconds(3600));
        term.setAutoArchiveAt(clock.instant().plusSeconds(7200));
        term = semesters.save(term);
        course.setAcademicSemester(term);
        course.setSemester(term.getName());
        classes.save(course);
        User enrolled = newUser(Role.ROLE_STUDENT);
        User newcomer = newUser(Role.ROLE_STUDENT);
        members.save(ClassMember.builder().courseClass(course).student(enrolled)
                .joinedAt(Instant.parse("2026-11-01T08:00:00Z")).build());
        AttendanceSession closed = newSession(course, Instant.parse("2026-11-01T08:00:00Z"), SessionStatus.CLOSED);
        record(closed, enrolled);

        archive.archive(UUID.randomUUID(), course.getId());
        assertThrows(AppException.class, () -> enrollment.enroll(newcomer.getId(), course.getId()));
        assertThrows(AppException.class, () -> attendance.openSession(course.getId(), null, course.getLecturer().getId()));

        var restored = archive.restore(UUID.randomUUID(), course.getId(), null);
        assertThat(restored.status()).isEqualTo(ClassStatus.ACTIVE);
        assertThat(archive.restore(UUID.randomUUID(), course.getId(), null).status()).isEqualTo(ClassStatus.ACTIVE);

        enrollment.enroll(newcomer.getId(), course.getId());
        var live = attendance.openSession(course.getId(), currentOccurrence(course), course.getLecturer().getId());
        assertThat(live.getSessionId()).isNotNull();

        var detail = queries.getClassDetail(course.getId());
        assertThat(detail.memberCount()).isEqualTo(2);
        assertThat(detail.members()).allSatisfy(member -> assertThat(member.studentCode()).matches("SV9106[0-9]{3}"));
        assertThat(detail.attendance().closedSessionCount()).isEqualTo(1);
        assertThat(detail.attendance().presentCount()).isEqualTo(1);
        assertThat(detail.openSessionCount()).isEqualTo(1);
    }

    private OpenAttendanceSessionRequest currentOccurrence(CourseClass course) {
        LocalDate date = LocalDate.now(clock);
        var schedule = schedules.save(ClassSchedule.builder()
                .courseClass(course).dayOfWeek(date.getDayOfWeek().getValue())
                .startDate(date).endDate(date).startTime(LocalTime.of(9, 0))
                .endTime(LocalTime.of(11, 0)).build());
        return new OpenAttendanceSessionRequest(
                "schedule/" + schedule.getId() + "/" + date,
                new AttendanceLocationRequest(10.87, 106.80, 5.0, false, 0L));
    }

    private ErrorCode runConcurrently(Runnable first, Runnable second) throws Exception {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<ErrorCode> losing = transactions.execute(transaction -> {
                first.run();
                CountDownLatch started = new CountDownLatch(1);
                Future<ErrorCode> attempt = executor.submit(() -> {
                    started.countDown();
                    try {
                        second.run();
                        return null;
                    } catch (AppException error) {
                        return error.getErrorCode();
                    }
                });
                try {
                    assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(exception);
                }
                assertThrows(TimeoutException.class, () -> attempt.get(300, TimeUnit.MILLISECONDS));
                return attempt;
            });
            return losing.get(10, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }
    }

    private CourseClass newCourse() {
        String unique = UUID.randomUUID().toString();
        return classes.save(CourseClass.builder().name("Lớp thử").code(unique).semester("HK1").academicSemester(SemesterTestFixtures.ensure(semesters, "HK1"))
                .inviteCode(unique.substring(0, 12).toUpperCase(java.util.Locale.ROOT))
                .lecturer(newUser(Role.ROLE_LECTURER)).build());
    }

    private User newUser(Role role) {
        User fixture = User.builder().fullName("Tài khoản thử").email(UUID.randomUUID() + "@example.test")
                .passwordHash("disposable-test-fixture").role(role).build();
        return transactions.execute(status -> {
            if (role != Role.ROLE_ADMIN) {
                String unit = role == Role.ROLE_STUDENT ? "major-information-systems" : "faculty-information-systems";
                academicCodes.issue(fixture, unit, Instant.parse("2091-01-01T00:00:00Z"));
            }
            return users.save(fixture);
        });
    }

    private AttendanceSession newSession(CourseClass course, Instant opened, SessionStatus status) {
        var session = AttendanceSession.builder().courseClass(course).createdAt(opened).status(status);
        if (status == SessionStatus.OPEN) {
            session.occurrenceKey("fixture/" + UUID.randomUUID()).scheduledEndAt(clock.instant().plusSeconds(3600));
        }
        return sessions.save(session.build());
    }

    private void record(AttendanceSession session, User user) {
        records.save(AttendanceRecord.builder().session(session).student(user).status(AttendanceStatus.PRESENT)
                .deviceId(user.getId().toString()).build());
    }
}
