package vn.edu.uit.edulens.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.uit.edulens.dto.request.AttendanceCheckInRequest;
import vn.edu.uit.edulens.dto.request.OpenAttendanceSessionRequest;
import vn.edu.uit.edulens.dto.request.AttendanceLocationRequest;
import vn.edu.uit.edulens.dto.request.admin.AdminSemesterRequest;
import vn.edu.uit.edulens.dto.response.LiveAttendanceSessionResponse;
import vn.edu.uit.edulens.entity.AttendanceRecord;
import vn.edu.uit.edulens.entity.AttendanceSession;
import vn.edu.uit.edulens.entity.ClassMember;
import vn.edu.uit.edulens.entity.ClassSchedule;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.AttendanceStatus;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.entity.enums.SessionStatus;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.AttendanceRecordRepository;
import vn.edu.uit.edulens.repository.AttendanceSessionRepository;
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.UserRepository;

import vn.edu.uit.edulens.repository.SemesterRepository;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.jpa.hibernate.ddl-auto=validate",

        "app.demo.seed-enabled=false"
})
@AutoConfigureMockMvc
class AdminAttendancePostgresIT {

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

    @Autowired private MockMvc mvc;
    @Autowired private SemesterRepository semesters;
    @Autowired private SemesterService semesterService;
    @Autowired private TransactionTemplate transactions;
    @Autowired private AdminAttendanceService adminAttendance;
    @Autowired private AdminClassArchiveService archive;
    @Autowired private AttendanceService attendance;
    @Autowired private CourseClassRepository classes;
    @Autowired private AttendanceSessionRepository sessions;
    @Autowired private vn.edu.uit.edulens.repository.ClassScheduleRepository schedules;
    @Autowired private AttendanceRecordRepository records;
    @Autowired private ClassMemberRepository members;
    @Autowired private UserRepository users;
    @Autowired private AcademicCodeIssuer academicCodes;

    @MockBean private SimpMessagingTemplate messagingTemplate;
    @MockBean private AttendanceExpiryJob expiryJob;

    @BeforeEach
    void resetMocks() {
        clearInvocations(messagingTemplate);
    }

    @Test
    void scheduledLessonsDriveAttendanceAcrossStudentTeacherAndAdminResponses() throws Exception {
        CourseClass course = newCourse("ATT-" + UUID.randomUUID());
        var zone = ZoneId.of("Asia/Ho_Chi_Minh");
        var lastCompletedDay = LocalDate.now(zone).minusDays(1);
        var start = lastCompletedDay.minusWeeks(6);
        var schedule = schedules.save(ClassSchedule.builder().courseClass(course)
                .dayOfWeek(start.getDayOfWeek().getValue()).startDate(start).endDate(start.plusWeeks(9))
                .startTime(LocalTime.of(9, 0)).endTime(LocalTime.of(11, 0)).build());
        var students = new ArrayList<User>();
        for (int index = 0; index < 20; index++) {
            User student = newUser(Role.ROLE_STUDENT);
            students.add(student);
            members.save(ClassMember.builder().courseClass(course).student(student)
                    .joinedAt(start.atStartOfDay(zone).toInstant()).build());
        }
        UUID firstSession = null;
        for (int lesson = 0; lesson < 5; lesson++) {
            LocalDate date = start.plusWeeks(lesson);
            Instant end = date.atTime(11, 0).atZone(zone).toInstant();
            AttendanceSession session = sessions.save(AttendanceSession.builder().courseClass(course)
                    .occurrenceKey("schedule/" + schedule.getId() + "/" + date)
                    .createdAt(end.minusSeconds(7000)).scheduledEndAt(end)
                    .closedAt(end).status(SessionStatus.CLOSED).build());
            if (lesson == 0) firstSession = session.getId();
            for (int index = 0; index < students.size(); index++) {
                boolean wasPresent = (index + lesson) % 5 != 0;
                if (lesson == 0 && (index == 5 || index == 10)) wasPresent = true;
                if (lesson == 1 && (index == 1 || index == 2)) wasPresent = false;
                var status = wasPresent ? AttendanceStatus.PRESENT : AttendanceStatus.ABSENT;
                records.save(AttendanceRecord.builder().session(session).student(students.get(index))
                        .status(status).scannedAt(end.minusSeconds(60)).build());
            }
        }

        var student = new vn.edu.uit.edulens.security.CustomUserDetails(students.getFirst());
        var lecturer = new vn.edu.uit.edulens.security.CustomUserDetails(course.getLecturer());
        mvc.perform(get("/api/v1/classes/{id}", course.getId()).with(user(student)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.attendanceSummary.completedLessonCount").value(7))
                .andExpect(jsonPath("$.data.attendanceSummary.presentCount").value(4))
                .andExpect(jsonPath("$.data.attendanceSummary.rate").value(57.1));
        mvc.perform(get("/api/v1/home/summary").with(user(student)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.attendanceSummary.expectedCount").value(7));
        mvc.perform(get("/api/v1/classes/{id}/statistics", course.getId()).with(user(lecturer)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.attendanceSummary.expectedCount").value(140));
        attendanceReport("/attendance-by-class", course.getAcademicSemester().getId(), null)
                .andExpect(jsonPath("$.data.items[0].attendanceSummary.closedSessionCount").value(5))
                .andExpect(jsonPath("$.data.items[0].attendanceSummary.presentCount").value(80))
                .andExpect(jsonPath("$.data.items[0].attendanceSummary.expectedCount").value(140))
                .andExpect(jsonPath("$.data.items[0].attendanceSummary.rate").value(57.1));
        attendanceReport("/overview", course.getAcademicSemester().getId(), null)
                .andExpect(jsonPath("$.data.attendanceSummary.expectedCount").value(140))
                .andExpect(jsonPath("$.data.attendanceTrend[12].attendanceSummary.expectedCount").value(20))
                .andExpect(jsonPath("$.data.attendanceTrend[12].attendanceSummary.rate").value(0.0));
        mvc.perform(get("/api/v1/admin/attendance/sessions/{id}", firstSession).with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.presentCount").value(18))
                .andExpect(jsonPath("$.data.expectedCount").value(20))
                .andExpect(jsonPath("$.data.attendanceRate").value(90.0));
        var csv = attendanceReport("/exports/attendance-sessions", course.getAcademicSemester().getId(), null)
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(csv).contains("Tỷ lệ có mặt trong phiên (%)", ",18,20,90.0%");

    }

    @Test
    void reloadingTodaysScheduleReportsTheStudentsOwnSuccessfulCheckIn() throws Exception {
        CourseClass course = newCourse();
        LocalDate today = LocalDate.now(ScheduleService.SCHOOL_ZONE);
        var schedule = schedules.save(ClassSchedule.builder().courseClass(course)
                .dayOfWeek(today.getDayOfWeek().getValue()).startDate(today).endDate(today)
                .startTime(LocalTime.MIN).endTime(LocalTime.of(23, 59)).build());
        User student = newUser(Role.ROLE_STUDENT);
        User classmate = newUser(Role.ROLE_STUDENT);
        for (User member : List.of(student, classmate)) {
            members.save(ClassMember.builder().courseClass(course).student(member).build());
        }
        var session = sessions.save(AttendanceSession.builder().courseClass(course)
                .occurrenceKey("schedule/" + schedule.getId() + "/" + today)
                .scheduledEndAt(Instant.now().plusSeconds(120))
                .latitude(10.87).longitude(106.80).radiusMeters(50.0).build());
        String scheduleUrl = "/api/v1/home/today-schedule";
        var principal = new vn.edu.uit.edulens.security.CustomUserDetails(student);

        var failedAttempt = new AttendanceCheckInRequest(session.getId(), "student-device",
                new AttendanceLocationRequest(11.0, 106.80, 5.0, false, 0L));
        assertThat(assertThrows(AppException.class, () -> attendance.checkIn(student.getId(), failedAttempt))
                .getErrorCode()).isEqualTo(ErrorCode.GPS_OUT_OF_RANGE);
        mvc.perform(get(scheduleUrl).with(user(principal)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].studentAttendanceStatus").doesNotExist());

        attendance.checkIn(student.getId(), new AttendanceCheckInRequest(session.getId(), "student-device",
                new AttendanceLocationRequest(10.87, 106.80, 5.0, false, 0L)));
        mvc.perform(get(scheduleUrl).with(user(principal)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].attendanceSessionId").value(session.getId().toString()))
                .andExpect(jsonPath("$.data[0].attendanceSessionStatus").value("OPEN"))
                .andExpect(jsonPath("$.data[0].studentAttendanceStatus").value("PRESENT"));
        mvc.perform(get(scheduleUrl).with(user(new vn.edu.uit.edulens.security.CustomUserDetails(classmate))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].studentAttendanceStatus").doesNotExist());
    }

    @Test
    void legacyAdminCloseLeavesSessionAndRosterUnchangedUntilOwnerCloses() throws Exception {
        CourseClass course = newCourse();
        User present = newUser(Role.ROLE_STUDENT);
        User pending = newUser(Role.ROLE_STUDENT);
        var joinedAt = Instant.now().minusSeconds(60);
        for (User student : List.of(present, pending)) {
            members.save(ClassMember.builder().courseClass(course).student(student).joinedAt(joinedAt).build());
        }
        AttendanceSession session = openSession(course, null, 10.87, 106.80, 45.0);
        presentRecord(session, present, "EXISTING");
        UUID id = session.getId();

        mvc.perform(put("/api/v1/admin/attendance/sessions/{id}/close", id).with(user("admin").roles("ADMIN")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(ErrorCode.FORBIDDEN.getCode()));
        var unchanged = sessions.findById(id).orElseThrow();
        assertThat(unchanged.getStatus()).isEqualTo(SessionStatus.OPEN);
        assertThat(unchanged.getClosedAt()).isNull();
        assertThat(unchanged.getRevision()).isEqualTo(session.getRevision());
        assertThat(records.findBySessionId(id)).singleElement()
                .satisfies(record -> assertThat(record.getStatus()).isEqualTo(AttendanceStatus.PRESENT));
        verifyNoInteractions(messagingTemplate);

        User otherLecturer = newUser(Role.ROLE_LECTURER);
        var failure = assertThrows(AppException.class, () -> attendance.closeSession(id, otherLecturer.getId()));
        assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN);
        assertThat(sessions.findById(id).orElseThrow().getStatus()).isEqualTo(SessionStatus.OPEN);

        UUID owner = course.getLecturer().getId();
        var retry = runLockedPair(() -> {
            var result = attendance.closeSession(id, owner);
            verifyNoInteractions(messagingTemplate);
            return result;
        }, () -> attendance.closeSession(id, owner));
        assertThat(retry.getStatus()).isEqualTo("CLOSED");
        assertThat(retry.getPresentCount()).isEqualTo(1);
        assertThat(retry.getAbsentCount()).isEqualTo(1);
        var closedAt = sessions.findById(id).orElseThrow().getClosedAt();
        assertThat(closedAt).isNotNull().isBefore(session.getScheduledEndAt());
        attendance.closeSession(id, owner);
        assertThat(sessions.findById(id).orElseThrow().getClosedAt()).isEqualTo(closedAt);
        verify(messagingTemplate, times(1)).convertAndSend(
                eq("/topic/attendance-sessions/" + id + "/live"), any(LiveAttendanceSessionResponse.class));
    }

    @Test
    void closingBeforeAnOpenRetryKeepsTheSameSessionAndLocation() throws Exception {
        CourseClass course = newCourse();
        AttendanceSession original = openSession(course, null, 10.10, 106.10, 50);
        UUID lecturerId = course.getLecturer().getId();
        var retry = new OpenAttendanceSessionRequest(original.getOccurrenceKey(),
                new AttendanceLocationRequest(10.99, 106.99, 5.0, false, 0L));

        var reopened = runLockedPair(
                () -> attendance.closeSession(original.getId(), lecturerId),
                () -> attendance.openSession(course.getId(), retry, lecturerId)
        );

        var persisted = sessions.findById(original.getId()).orElseThrow();
        assertThat(persisted.getStatus()).isEqualTo(SessionStatus.CLOSED);
        assertThat(persisted.getLatitude()).isEqualTo(10.10);
        assertThat(reopened.getSessionId()).isEqualTo(original.getId());
        assertThat(sessions.findByCourseClassIdOrderByCreatedAtDesc(course.getId())).hasSize(1);
    }

    @Test
    void manualEditsWaitForCloseAndDoNotWriteWhenTheSessionWasSealed() throws Exception {
        CourseClass course = newCourse();
        User student = newUser(Role.ROLE_STUDENT);
        members.save(ClassMember.builder().courseClass(course).student(student).build());
        AttendanceSession session = openSession(course, null, 10.87, 106.8031, 50);
        UUID owner = course.getLecturer().getId();
        attendance.updateStudent(session.getId(), student.getId(), AttendanceStatus.PRESENT, owner);

        var errorCode = runLockedPair(
                () -> attendance.closeSession(session.getId(), owner),
                () -> {
                    try {
                        attendance.updateStudent(session.getId(), student.getId(), AttendanceStatus.ABSENT, owner);
                        return null;
                    } catch (AppException error) {
                        return error.getErrorCode();
                    }
                });

        assertThat(errorCode).isEqualTo(ErrorCode.SESSION_CLOSED);
        assertThat(records.findBySessionIdAndStudentId(session.getId(), student.getId()).orElseThrow().getStatus())
                .isEqualTo(AttendanceStatus.PRESENT);
        assertThat(sessions.findById(session.getId()).orElseThrow().getRevision()).isEqualTo(2);
    }

    @Test
    @Transactional
    void expiryRejectsManualEditsAndClosesAtScheduledTime() {
        CourseClass course = newCourse();
        User student = newUser(Role.ROLE_STUDENT);
        var session = openSession(course, null, 10.87, 106.8031, 50);
        Instant deadline = Instant.now().minusSeconds(5).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        members.save(ClassMember.builder().courseClass(course).student(student)
                .joinedAt(deadline.minusSeconds(60)).build());
        session.setScheduledEndAt(deadline);
        sessions.saveAndFlush(session);

        assertThat(sessions.findById(session.getId()).orElseThrow().getStatus()).isEqualTo(SessionStatus.OPEN);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> attendance.updateStudent(session.getId(),
                        student.getId(), AttendanceStatus.PRESENT, course.getLecturer().getId()))
                .isInstanceOfSatisfying(AppException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.SESSION_CLOSED));
        assertThat(sessions.findById(session.getId()).orElseThrow().getStatus()).isEqualTo(SessionStatus.OPEN);

        attendance.closeExpiredSession(session.getId());

        var sealed = sessions.findById(session.getId()).orElseThrow();
        assertThat(sealed.getStatus()).isEqualTo(SessionStatus.CLOSED);
        assertThat(sealed.getClosedAt()).isEqualTo(deadline);
        assertThat(records.findBySessionId(session.getId())).singleElement().satisfies(record -> {
            assertThat(record.getStudent().getId()).isEqualTo(student.getId());
            assertThat(record.getStatus()).isEqualTo(AttendanceStatus.ABSENT);
        });
    }

    @Test
    void differentManualRecordsDoNotClaimADeviceAndDeviceIsReservedOnlyAfterSuccessfulCheckIn() {
        CourseClass course = newCourse();
        User first = newUser(Role.ROLE_STUDENT);
        User second = newUser(Role.ROLE_STUDENT);
        members.save(ClassMember.builder().courseClass(course).student(first).build());
        members.save(ClassMember.builder().courseClass(course).student(second).build());
        AttendanceSession session = openSession(course, null, 10.87, 106.8031, 50);
        UUID owner = course.getLecturer().getId();
        attendance.updateStudent(session.getId(), first.getId(), AttendanceStatus.PRESENT, owner);
        attendance.updateStudent(session.getId(), second.getId(), AttendanceStatus.PRESENT, owner);

        assertThat(records.findBySessionId(session.getId())).hasSize(2)
                .allSatisfy(record -> assertThat(record.getDeviceId()).isNull());
        var wrong = new AttendanceCheckInRequest(session.getId(), "one-phone",
                new AttendanceLocationRequest(11.0, 106.8031, 5.0, false, 0L));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> attendance.checkIn(first.getId(), wrong))
                .isInstanceOfSatisfying(AppException.class, error ->
                        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.GPS_OUT_OF_RANGE));
        var right = new AttendanceCheckInRequest(session.getId(), "one-phone",
                new AttendanceLocationRequest(10.87, 106.8031, 5.0, false, 0L));
        var manual = records.findBySessionIdAndStudentId(session.getId(), second.getId()).orElseThrow();
        var checkIn = attendance.checkIn(second.getId(), right);
        var stored = records.findBySessionIdAndStudentId(session.getId(), second.getId()).orElseThrow();
        assertThat(stored.getManuallyUpdatedAt()).isEqualTo(manual.getManuallyUpdatedAt());
        assertThat(stored.getScannedAt()).isAfter(manual.getManuallyUpdatedAt());
        assertThat(Instant.parse(checkIn.getScannedAt())).isEqualTo(stored.getScannedAt());
        assertThat(attendance.checkIn(second.getId(), right).getScannedAt()).isEqualTo(checkIn.getScannedAt());

        var detail = adminAttendance.getSessionDetail(session.getId());
        assertThat(detail.attendees()).filteredOn(row -> row.studentId().equals(second.getId())).singleElement()
                .satisfies(row -> assertThat(row.source()).isEqualTo(AttendanceRecord.Source.DEVICE_REPORTED_GPS));
        assertThat(detail.attendees()).filteredOn(row -> row.studentId().equals(first.getId())).singleElement()
                .satisfies(row -> assertThat(row.source()).isEqualTo(AttendanceRecord.Source.LECTURER));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> attendance.checkIn(first.getId(), right))
                .isInstanceOfSatisfying(AppException.class, error ->
                        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.DEVICE_ALREADY_USED));
    }

    @Test
    void concurrentLecturerCloseAndStudentCheckInSerializeOnSessionRowInBothOrders() throws Exception {
        // Order A: Lecturer locks & closes first -> concurrent checkIn returns SESSION_CLOSED and only the finalized absence remains
        CourseClass c1 = newCourse();
        User st1 = newUser(Role.ROLE_STUDENT);
        members.save(ClassMember.builder().courseClass(c1).student(st1).joinedAt(Instant.now().minusSeconds(60)).build());
        AttendanceSession s1 = openSession(c1, "00:11:22:33:44:55", 10.8700, 106.8031, 50.0);
        AttendanceCheckInRequest req1 = AttendanceCheckInRequest.builder()
                .sessionId(s1.getId()).location(new AttendanceLocationRequest(10.87, 106.8031, 5.0, false, 0L)).deviceId("DEV-A1").build();

        ErrorCode checkInError = runLockedPair(
                () -> attendance.closeSession(s1.getId(), c1.getLecturer().getId()),
                () -> {
                    try {
                        attendance.checkIn(st1.getId(), req1);
                        return null;
                    } catch (AppException error) {
                        return error.getErrorCode();
                    }
                }
        );

        assertThat(checkInError).isEqualTo(ErrorCode.SESSION_CLOSED);
        assertThat(records.findBySessionId(s1.getId())).singleElement().satisfies(record -> {
            assertThat(record.getStatus()).isEqualTo(AttendanceStatus.ABSENT);
            assertThat(record.getDeviceId()).isNull();
        });

        // Order B: checkIn locks session first & commits record before the lecturer closes -> close reflects the check-in
        CourseClass c2 = newCourse();
        User st2 = newUser(Role.ROLE_STUDENT);
        Instant joinedAt = Instant.now().minusSeconds(60);
        members.save(ClassMember.builder().courseClass(c2).student(st2).joinedAt(joinedAt).build());
        AttendanceSession s2 = openSession(c2, "00:11:22:33:44:55", 10.8700, 106.8031, 50.0);
        AttendanceCheckInRequest req2 = AttendanceCheckInRequest.builder()
                .sessionId(s2.getId()).location(new AttendanceLocationRequest(10.87, 106.8031, 5.0, false, 0L)).deviceId("DEV-B1").build();

        var closedItem = runLockedPair(
                () -> attendance.checkIn(st2.getId(), req2),
                () -> attendance.closeSession(s2.getId(), c2.getLecturer().getId())
        );

        assertThat(closedItem.getStatus()).isEqualTo("CLOSED");
        assertThat(closedItem.getPresentCount()).isEqualTo(1);
        assertThat(closedItem.getTotalStudents()).isEqualTo(1);
    }

    @Test
    void sealedRosterSurvivesStudentsLeavingAndJoiningTheClass() {
        CourseClass course = newCourse();
        User present = newUser(Role.ROLE_STUDENT);
        User absent = newUser(Role.ROLE_STUDENT);
        User joinedLater = newUser(Role.ROLE_STUDENT);
        ClassMember presentMember = members.save(ClassMember.builder().courseClass(course).student(present).build());
        members.save(ClassMember.builder().courseClass(course).student(absent).build());
        AttendanceSession session = openSession(course, null, 10.87, 106.8031, 50);
        UUID lecturer = course.getLecturer().getId();
        attendance.updateStudent(session.getId(), present.getId(), AttendanceStatus.PRESENT, lecturer);
        var sealed = attendance.closeSession(session.getId(), lecturer);

        members.deleteById(presentMember.getId());
        members.save(ClassMember.builder().courseClass(course).student(joinedLater).build());

        var snapshot = attendance.getLiveSession(session.getId(), lecturer);
        assertThat(snapshot.getRevision()).isEqualTo(sealed.getRevision());
        assertThat(snapshot.getAttendees()).extracting(LiveAttendanceSessionResponse.AttendeeItem::getStudentId)
                .containsExactlyInAnyOrder(present.getId(), absent.getId());
        assertThat(snapshot.getPresentCount()).isEqualTo(1);
        assertThat(snapshot.getAbsentCount()).isEqualTo(1);
        assertThat(adminAttendance.getSessionDetail(session.getId()).expectedCount()).isEqualTo(2);
        assertThat(sessions.summarizeClosedAttendanceBySessionIds(java.util.List.of(session.getId())).getFirst()
                .getPresentCount()).isEqualTo(1);
    }

    @Test
    void closingOpenSessionUnblocksArchiveAndStudentAlertsQueryWorksOnPostgres() {
        CourseClass course = newCourse();
        Instant base = Instant.parse("2026-11-01T08:00:00Z");
        User exact20 = newUser(Role.ROLE_STUDENT);
        User warningOver20 = newUser(Role.ROLE_STUDENT);
        User droppedStudent = newUser(Role.ROLE_STUDENT);

        members.save(ClassMember.builder().courseClass(course).student(exact20).joinedAt(base.minusSeconds(60)).build());
        members.save(ClassMember.builder().courseClass(course).student(warningOver20).joinedAt(base.minusSeconds(60)).build());
        ClassMember droppedMember = members.save(
                ClassMember.builder().courseClass(course).student(droppedStudent).joinedAt(base.minusSeconds(60)).build());

        var zone = ZoneId.of("Asia/Ho_Chi_Minh");
        var first = base.atZone(zone).toLocalDate();
        var schedule = schedules.save(ClassSchedule.builder().courseClass(course)
                .dayOfWeek(first.getDayOfWeek().getValue()).startDate(first).endDate(first.plusWeeks(4))
                .startTime(LocalTime.of(15, 0)).endTime(LocalTime.of(16, 0)).build());
        for (int i = 0; i < 5; i++) {
            var day = first.plusWeeks(i);
            var begins = day.atTime(15, 0).atZone(zone).toInstant();
            var ends = day.atTime(16, 0).atZone(zone).toInstant();
            AttendanceSession closed = sessions.save(AttendanceSession.builder()
                    .courseClass(course).status(SessionStatus.CLOSED)
                    .occurrenceKey(ScheduleService.regularKey(schedule.getId(), day)).scheduledEndAt(ends)
                    .createdAt(begins).closedAt(ends).build());
            records.save(AttendanceRecord.builder().session(closed).student(exact20)
                    .status(i < 4 ? AttendanceStatus.PRESENT : AttendanceStatus.ABSENT).scannedAt(ends).build());
            records.save(AttendanceRecord.builder().session(closed).student(warningOver20)
                    .status(i < 3 ? AttendanceStatus.PRESENT : AttendanceStatus.ABSENT).scannedAt(ends).build());
        }

        // 1 OPEN session: droppedStudent scans then leaves class
        AttendanceSession open = openSession(course, "00:11:22:33:44:55", 10.87, 106.8031, 50.0);
        presentRecord(open, droppedStudent, "DROP-1");
        presentRecord(open, exact20, "EXACT-OPEN");
        members.delete(droppedMember);

        var sessionPage = adminAttendance.listSessions(course.getCode(), course.getSemester(), course.getId(), SessionStatus.OPEN, 0, 20);
        assertThat(sessionPage.items()).hasSize(1);
        assertThat(sessionPage.items().get(0).presentCount()).isEqualTo(1L);
        assertThat(sessionPage.items().get(0).expectedCount()).isEqualTo(2L);
        assertThat(sessionPage.items().get(0).attendanceRate()).isEqualTo(50.0);

        var studentAlerts = adminAttendance.listHighAbsenceStudents(null, course.getSemester(), course.getId(), 0, 20);
        assertThat(studentAlerts.items()).hasSize(1);
        assertThat(studentAlerts.items().get(0).studentId()).isEqualTo(warningOver20.getId());
        assertThat(studentAlerts.items().get(0).absentCount()).isEqualTo(2L);
        assertThat(studentAlerts.items().get(0).eligibleSessionCount()).isEqualTo(5L);

        assertThat(sessions.existsByIdAndCourseClassLecturerId(open.getId(), course.getLecturer().getId())).isTrue();
        assertThat(sessions.existsByIdAndCourseClassLecturerId(open.getId(), exact20.getId())).isFalse();

        // Closing the open session unblocks archive
        assertThrows(AppException.class, () -> archive.archive(UUID.randomUUID(), course.getId()));
        attendance.closeSession(open.getId(), course.getLecturer().getId());
        assertThat(archive.archive(UUID.randomUUID(), course.getId()).status()).isEqualTo(ClassStatus.ARCHIVED);
    }

    @Test
    @Transactional
    void qrAttendanceReportsAndExportsUseSemesterIdBeforeAggregating() throws Exception {
        String originalName = "Kỳ điểm danh cần lọc";
        String otherName = "Kỳ điểm danh khác";
        String newName = "Kỳ điểm danh đã đổi tên";
        CourseClass selected = newCourse(originalName);
        CourseClass other = newCourse(otherName);
        Instant now = Instant.now();
        var zone = ZoneId.of("Asia/Ho_Chi_Minh");
        var yesterday = now.atZone(zone).toLocalDate().minusDays(1);
        var starts = yesterday.atTime(9, 0).atZone(zone).toInstant();
        var ends = yesterday.atTime(11, 0).atZone(zone).toInstant();
        for (CourseClass course : List.of(selected, other)) {
            User student = newUser(Role.ROLE_STUDENT);
            members.save(ClassMember.builder().courseClass(course).student(student)
                    .joinedAt(starts.minusSeconds(600)).build());
            var schedule = schedules.save(ClassSchedule.builder().courseClass(course)
                    .startDate(yesterday).endDate(yesterday).dayOfWeek(yesterday.getDayOfWeek().getValue())
                    .startTime(LocalTime.of(9, 0)).endTime(LocalTime.of(11, 0)).build());
            var session = sessions.save(AttendanceSession.builder().courseClass(course).status(SessionStatus.CLOSED)
                    .occurrenceKey(ScheduleService.regularKey(schedule.getId(), yesterday)).scheduledEndAt(ends)
                    .createdAt(starts).closedAt(ends).build());
            records.save(AttendanceRecord.builder().session(session).student(student)
                    .status(AttendanceStatus.ABSENT).scannedAt(ends).build());
        }

        sessions.save(AttendanceSession.builder().courseClass(other).status(SessionStatus.CLOSED)
                .createdAt(now.minusSeconds(240)).closedAt(now.minusSeconds(30)).build());

        UUID semesterId = selected.getAcademicSemester().getId();
        assertFilteredAttendanceReports(selected, other, semesterId, originalName);

        LocalDate today = LocalDate.now();
        semesterService.update(UUID.randomUUID(), semesterId, new AdminSemesterRequest(
                newName, today, today.plusDays(30), now.minusSeconds(60), now.plusSeconds(60),
                now.plus(31, ChronoUnit.DAYS)));

        assertFilteredAttendanceReports(selected, other, semesterId, newName);
        UUID missingId = UUID.randomUUID();
        attendanceReport("/attendance/summary", missingId, newName)
                .andExpect(jsonPath("$.data.closedSessionCount").value(0));
        attendanceReport("/attendance/sessions", missingId, newName)
                .andExpect(jsonPath("$.data.totalElements").value(0));
        attendanceReport("/exports/attendance-sessions", missingId, newName)
                .andExpect(header().string("X-Export-Row-Count", "0"));

        mvc.perform(get("/api/v1/admin/attendance/sessions").with(user("admin").roles("ADMIN"))
                        .param("semesterId", semesterId.toString()).param("classId", other.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(0));
    }

    private void assertFilteredAttendanceReports(CourseClass selected, CourseClass other, UUID semesterId,
                                                 String displayName) throws Exception {
        attendanceReport("/attendance/summary", semesterId, other.getSemester())
                .andExpect(jsonPath("$.data.closedSessionCount").value(1))
                .andExpect(jsonPath("$.data.lowAttendanceClassCount").value(1))
                .andExpect(jsonPath("$.data.highAbsenceStudentCount").value(1));
        for (String path : List.of("/attendance/sessions", "/attendance/alerts/classes", "/attendance/alerts/students")) {
            attendanceReport(path, semesterId, other.getSemester())
                    .andExpect(jsonPath("$.data.items[0].classId").value(selected.getId().toString()))
                    .andExpect(jsonPath("$.data.totalElements").value(1));
        }
        for (String path : List.of("/exports/attendance-sessions", "/exports/attendance-alerts-classes",
                "/exports/attendance-alerts-students")) {
            var result = attendanceReport(path, semesterId, other.getSemester())
                    .andExpect(header().string("X-Export-Row-Count", "1")).andReturn().getResponse();
            var csv = assertThat(result.getContentAsString(StandardCharsets.UTF_8))
                    .contains(selected.getCode())
                    .doesNotContain(other.getCode());
            if (!path.equals("/exports/attendance-alerts-classes")) {
                csv.contains(displayName).doesNotContain(other.getSemester());
            }
        }
        attendanceReport("/attendance/sessions", semesterId, other.getSemester())
                .andExpect(jsonPath("$.data.items[0].semester").value(displayName));
    }

    private ResultActions attendanceReport(String path, UUID semesterId, String legacyName) throws Exception {
        return mvc.perform(get("/api/v1/admin" + path).with(user("admin").roles("ADMIN"))
                        .param("semesterId", semesterId.toString()).param("semester", legacyName == null ? "" : legacyName)
                        .param("size", "1"))
                .andExpect(status().isOk());
    }

    private <T> T runLockedPair(Callable<?> firstInTx, Callable<T> secondConcurrent) throws Exception {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<T> secondFuture = transactions.execute(status -> {
                try {
                    firstInTx.call();
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
                CountDownLatch started = new CountDownLatch(1);
                Future<T> attempt = executor.submit(() -> {
                    started.countDown();
                    return secondConcurrent.call();
                });
                try {
                    assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(e);
                }
                assertThrows(TimeoutException.class, () -> attempt.get(300, TimeUnit.MILLISECONDS));
                return attempt;
            });
            return secondFuture.get(10, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }
    }

    private CourseClass newCourse() {
        return newCourse("HK_QR");
    }

    private CourseClass newCourse(String semesterName) {
        String unique = UUID.randomUUID().toString();
        User lecturer = newUser(Role.ROLE_LECTURER);
        return classes.save(CourseClass.builder()
                .name("Lớp QR Test")
                .code("QR-" + unique.substring(0, 8))
                .semester(semesterName).academicSemester(SemesterTestFixtures.ensure(semesters, semesterName))
                .inviteCode(unique.substring(0, 12).toUpperCase(Locale.ROOT))
                .lecturer(lecturer)
                .status(ClassStatus.ACTIVE)
                .build());
    }

    private User newUser(Role role) {
        User fixture = User.builder()
                .fullName("Người dùng " + UUID.randomUUID().toString().substring(0, 6))
                .email(UUID.randomUUID() + "@uniclass.app")
                .passwordHash("disposable-test-fixture")
                .role(role)
                .build();
        return transactions.execute(status -> {
            if (role != Role.ROLE_ADMIN) {
                String unit = role == Role.ROLE_STUDENT ? "major-information-systems" : "faculty-information-systems";
                academicCodes.issue(fixture, unit, Instant.parse("2091-01-01T00:00:00Z"));
            }
            return users.save(fixture);
        });
    }

    private AttendanceSession openSession(CourseClass course, String bssid, double lat, double lon, double radius) {
        return sessions.save(AttendanceSession.builder()
                .courseClass(course)
                .wifiBssid(bssid)
                .occurrenceKey("fixture/" + UUID.randomUUID())
                .scheduledEndAt(Instant.now().plusSeconds(120))
                .latitude(lat)
                .longitude(lon)
                .radiusMeters(radius)
                .status(SessionStatus.OPEN)
                .createdAt(Instant.now().minusSeconds(30))
                .build());
    }

    private void presentRecord(AttendanceSession session, User student, String deviceId) {
        records.save(AttendanceRecord.builder()
                .session(session)
                .student(student)
                .deviceId(deviceId)
                .status(AttendanceStatus.PRESENT)
                .scannedAt(Instant.now())
                .build());
    }
}
