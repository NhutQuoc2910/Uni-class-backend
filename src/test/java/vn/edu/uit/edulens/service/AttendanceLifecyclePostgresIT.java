package vn.edu.uit.edulens.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.uit.edulens.dto.request.AttendanceLocationRequest;
import vn.edu.uit.edulens.dto.request.OpenAttendanceSessionRequest;
import vn.edu.uit.edulens.dto.response.TodayScheduleItem;
import vn.edu.uit.edulens.entity.*;
import vn.edu.uit.edulens.entity.enums.AttendanceStatus;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.entity.enums.SessionStatus;
import vn.edu.uit.edulens.entity.enums.UserStatus;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.*;

import vn.edu.uit.edulens.repository.SemesterRepository;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@SpringBootTest(properties = {"spring.jpa.hibernate.ddl-auto=validate", "app.demo.seed-enabled=false"})
class AttendanceLifecyclePostgresIT {
    @DynamicPropertySource
    static void useDisposableDatabase(DynamicPropertyRegistry registry) {
        AdminAttendancePostgresIT.useDisposableDatabase(registry);
    }

    @Autowired private SemesterRepository semesters;
    @Autowired AttendanceService attendance;
    @Autowired ClassService classService;
    @Autowired AdminClassMemberService adminMembers;
    @Autowired HomeService home;
    @Autowired AttendanceSessionRepository sessions;
    @Autowired AttendanceRecordRepository records;
    @Autowired CourseClassRepository courses;
    @Autowired UserRepository users;
    @Autowired private AcademicCodeIssuer academicCodes;
    @Autowired ClassMemberRepository members;
    @Autowired TransactionTemplate transactions;
    @MockBean AttendanceExpiryJob scheduler;
    @MockBean ScheduleService schedule;
    @MockBean Clock clock;

    private CourseClass course;
    private User lecturer;

    @BeforeEach
    void createCourse() {
        when(clock.instant()).thenAnswer(invocation -> Instant.now());
        lecturer = user(Role.ROLE_LECTURER);
        String code = UUID.randomUUID().toString().substring(0, 8);
        course = courses.save(CourseClass.builder().code(code).name("Lớp " + code)
                .inviteCode(code).semester("HK1").academicSemester(SemesterTestFixtures.ensure(semesters, "HK1")).lecturer(lecturer).build());
    }

    @Test
    void rosterChangesAdvanceRevisionAndReflectMembershipInAnOpenSession() {
        User student = user(Role.ROLE_STUDENT);
        AttendanceSession open = sessionEndingAt(Instant.now().plusSeconds(60));

        adminMembers.add(UUID.randomUUID(), course.getId(), student.getId(), false);

        var added = attendance.getLiveSession(open.getId(), lecturer.getId());
        assertThat(added.getRevision()).isEqualTo(1);
        assertThat(added.getPendingCount()).isEqualTo(1);
        assertThat(added.getAttendees()).extracting(item -> item.getStudentId()).containsExactly(student.getId());

        adminMembers.remove(UUID.randomUUID(), course.getId(), student.getId());

        var removed = attendance.getLiveSession(open.getId(), lecturer.getId());
        assertThat(removed.getRevision()).isEqualTo(2);
        assertThat(removed.getAttendees()).isEmpty();
    }

    @Test
    void attendanceDeliveryUsesTheCurrentLecturerAndAccountStatus() {
        User replacement = user(Role.ROLE_LECTURER);
        User admin = user(Role.ROLE_ADMIN);
        UUID sessionId = sessionEndingAt(Instant.now().plusSeconds(60)).getId();

        assertThat(sessions.canReceiveLiveAttendance(sessionId, lecturer.getId())).isTrue();
        assertThat(sessions.canReceiveLiveAttendance(sessionId, replacement.getId())).isFalse();
        assertThat(sessions.canReceiveLiveAttendance(sessionId, admin.getId())).isTrue();

        transactions.executeWithoutResult(status -> courses.findForUpdateById(course.getId())
                .orElseThrow().setLecturer(replacement));

        assertThat(sessions.canReceiveLiveAttendance(sessionId, lecturer.getId())).isFalse();
        assertThat(sessions.canReceiveLiveAttendance(sessionId, replacement.getId())).isTrue();
        assertThat(sessions.canReceiveLiveAttendance(sessionId, admin.getId())).isTrue();

        replacement.setStatus(UserStatus.LOCKED);
        users.save(replacement);
        assertThat(sessions.canReceiveLiveAttendance(sessionId, replacement.getId())).isFalse();
    }

    @Test
    void removingAnUnrecordedStudentAfterTheDeadlineFreezesTheirAbsence() {
        User student = user(Role.ROLE_STUDENT);
        members.save(ClassMember.builder().courseClass(course).student(student)
                .joinedAt(Instant.now().minusSeconds(120)).build());
        AttendanceSession expired = sessionEndingAt(Instant.now().minusSeconds(5));

        adminMembers.remove(UUID.randomUUID(), course.getId(), student.getId());

        var snapshot = attendance.getLiveSession(expired.getId(), lecturer.getId());
        assertThat(snapshot.getTotalStudents()).isEqualTo(1);
        assertThat(snapshot.getAbsentCount()).isEqualTo(1);
        assertThat(snapshot.getRevision()).isEqualTo(1);
    }

    @Test
    void closedAttendanceRatesFollowTheRosterOfEachSession() {
        var first = sessionEndingAt(Instant.now().plusSeconds(60));
        attendance.closeSession(first.getId(), lecturer.getId());
        var student = user(Role.ROLE_STUDENT);
        members.save(ClassMember.builder().courseClass(course).student(student).build());
        var second = sessionEndingAt(Instant.now().plusSeconds(60));
        attendance.updateStudent(second.getId(), student.getId(), AttendanceStatus.PRESENT, lecturer.getId());
        attendance.closeSession(second.getId(), lecturer.getId());

        assertThat(classService.getClasses(student.getId(), Role.ROLE_STUDENT).getFirst().getProgress()).isEqualTo(100);
        assertThat(home.getSummary(student.getId(), Role.ROLE_STUDENT).getAttendanceRate()).isEqualTo(100);
        assertThat(home.getSummary(lecturer.getId(), Role.ROLE_LECTURER).getAttendanceRate()).isEqualTo(100);
        assertThat(classService.getClasses(lecturer.getId(), Role.ROLE_LECTURER).getFirst().getProgress()).isEqualTo(100);
    }

    @Test
    void expiryClosesAtScheduledEndAndFreezesOnlyTheDueRoster() {
        User student = user(Role.ROLE_STUDENT);
        members.save(ClassMember.builder().courseClass(course).student(student)
                .joinedAt(Instant.now().minusSeconds(120)).build());
        Instant deadline = Instant.now().minusSeconds(10).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        var due = sessionEndingAt(deadline);
        var later = sessionEndingAt(Instant.now().plusSeconds(60));

        new AttendanceExpiryJob(sessions, attendance).closeDueSessions();

        var closed = sessions.findById(due.getId()).orElseThrow();
        assertThat(closed.getStatus()).isEqualTo(SessionStatus.CLOSED);
        assertThat(closed.getClosedAt()).isEqualTo(deadline);
        var report = attendance.getLiveSession(due.getId(), lecturer.getId());
        assertThat(report.getTotalStudents()).isEqualTo(1);
        assertThat(report.getAbsentCount()).isEqualTo(1);
        assertThat(report.getAttendees().getFirst().getStudentId()).isEqualTo(student.getId());
        assertThat(sessions.findById(later.getId()).orElseThrow().getStatus()).isEqualTo(SessionStatus.OPEN);
        assertThat(records.findBySessionId(later.getId())).isEmpty();
    }

    @Test
    void expirySkipsALockedSessionAndRetriesItOnTheNextRun() {
        var blocked = sessionEndingAt(Instant.now().minusSeconds(20));
        var available = sessionEndingAt(Instant.now().minusSeconds(10));
        var worker = new AttendanceExpiryJob(sessions, attendance);
        try (var executor = Executors.newSingleThreadExecutor()) {
            transactions.executeWithoutResult(status -> {
                sessions.findForUpdateById(blocked.getId()).orElseThrow();
                var attempt = executor.submit(worker::closeDueSessions);
                assertThat(attempt).succeedsWithin(3, TimeUnit.SECONDS);
                assertThat(sessions.findById(available.getId()).orElseThrow().getStatus()).isEqualTo(SessionStatus.CLOSED);
                assertThat(sessions.findById(blocked.getId()).orElseThrow().getStatus()).isEqualTo(SessionStatus.OPEN);
            });
        }
        worker.closeDueSessions();
        assertThat(sessions.findById(blocked.getId()).orElseThrow().getStatus()).isEqualTo(SessionStatus.CLOSED);
    }

    @Test
    void openRechecksTheTimeAfterResolvingTheSchedule() {
        LocalDate day = LocalDate.now(ScheduleService.SCHOOL_ZONE);
        Instant noon = day.atTime(12, 0).atZone(ScheduleService.SCHOOL_ZONE).toInstant();
        Instant end = day.plusDays(1).atStartOfDay(ScheduleService.SCHOOL_ZONE).toInstant().minusNanos(1);
        when(clock.instant()).thenReturn(noon);
        String key = "lesson/" + course.getId();
        when(schedule.occurrencesOn(any(), any())).thenAnswer(invocation -> {
            when(clock.instant()).thenReturn(end);
            return List.of(TodayScheduleItem.builder().classId(course.getId()).date(day).occurrenceKey(key)
                    .startTime(LocalTime.MIN).endTime(LocalTime.MAX).build());
        });
        var request = new OpenAttendanceSessionRequest(key, new AttendanceLocationRequest(10., 106., 5., false, 0L));

        assertThatThrownBy(() -> attendance.openSession(course.getId(), request, lecturer.getId()))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.OCCURRENCE_NOT_ACTIVE));
        assertThat(sessions.findByCourseClassIdOrderByCreatedAtDesc(course.getId())).isEmpty();
    }

    @Test
    void snapshotStatusAndRevisionDescribeTheSamePersistedState() {
        var expired = sessionEndingAt(Instant.now().minusSeconds(5));
        var before = transactions.execute(status -> attendance.toLiveSessionResponse(sessions.findById(expired.getId()).orElseThrow()));
        assertThat(before.getStatus()).isEqualTo("OPEN");
        assertThat(before.getRevision()).isZero();

        var sealed = attendance.getLiveSession(expired.getId(), lecturer.getId());
        assertThat(sealed.getStatus()).isEqualTo("CLOSED");
        assertThat(sealed.getRevision()).isEqualTo(1);
    }

    private AttendanceSession sessionEndingAt(Instant deadline) {
        return sessions.save(AttendanceSession.builder().courseClass(course).occurrenceKey(UUID.randomUUID().toString())
                .scheduledEndAt(deadline).createdAt(Instant.now().minusSeconds(60)).build());
    }

    private User user(Role role) {
        User fixture = User.builder().fullName("Sinh viên").email(UUID.randomUUID() + "@example.edu")
                .role(role).passwordHash("disposable-fixture").build();
        return transactions.execute(status -> {
            if (role != Role.ROLE_ADMIN) {
                String unit = role == Role.ROLE_STUDENT ? "major-information-systems" : "faculty-information-systems";
                academicCodes.issue(fixture, unit, Instant.parse("2091-01-01T00:00:00Z"));
            }
            return users.save(fixture);
        });
    }
}
