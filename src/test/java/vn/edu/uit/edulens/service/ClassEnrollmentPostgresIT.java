package vn.edu.uit.edulens.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.uit.edulens.dto.request.AttendanceCheckInRequest;
import vn.edu.uit.edulens.dto.request.AttendanceLocationRequest;
import vn.edu.uit.edulens.entity.*;
import vn.edu.uit.edulens.entity.enums.*;
import vn.edu.uit.edulens.repository.*;
import vn.edu.uit.edulens.security.CustomUserDetails;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.jpa.hibernate.ddl-auto=validate", "app.demo.seed-enabled=false", "app.lifecycle.scheduler-enabled=false"
})
@AutoConfigureMockMvc
class ClassEnrollmentPostgresIT {
    private static final Instant OPEN = ClassEnrollmentPolicyTest.OPEN;
    private static final Instant CLOSE = ClassEnrollmentPolicyTest.CLOSE;
    private static final Instant ARCHIVE = ClassEnrollmentPolicyTest.ARCHIVE;
    private static final String CLASSES = "/api/v1/classes";
    private static final String ADMIN_CLASSES = "/api/v1/admin/classes";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        AdminClassArchivePostgresIT.useDisposableDatabase(registry);
    }

    @Autowired MockMvc mvc;
    @Autowired TransactionTemplate transactions;
    @Autowired JdbcTemplate jdbc;
    @Autowired CourseClassRepository classes;
    @Autowired SemesterRepository semesters;
    @Autowired ClassMemberRepository members;
    @Autowired ClassScheduleRepository schedules;
    @Autowired UserRepository users;
    @Autowired AssignmentRepository assignments;
    @Autowired SubmissionRepository submissions;
    @Autowired MaterialRepository materials;
    @Autowired AttendanceService attendance;
    @Autowired AttendanceRecordRepository records;
    @Autowired AttendanceSessionRepository sessions;
    @Autowired AcademicCodeIssuer academicCodes;
    @MockBean Clock clock;
    @MockBean AttendanceExpiryJob expiry;

    private final AtomicReference<Instant> now = new AtomicReference<>();
    private Semester semester;
    private User lecturer;
    private User student;

    @BeforeEach
    void fixtures() {
        now.set(OPEN);
        when(clock.instant()).thenAnswer(invocation -> now.get());
        var configured = ClassEnrollmentPolicyTest.configuredSemester();
        configured.setName("Open catalog " + UUID.randomUUID().toString().substring(0, 12));
        semester = semesters.save(configured);
        lecturer = account(Role.ROLE_LECTURER, "Mai Anh");
        student = account(Role.ROLE_STUDENT, "Catalog student");
    }

    @Test
    void catalogueFiltersAndSortsWithFullClassesStillVisibleAtOpening() throws Exception {
        var first = course("NT118-B", "Lập trình", 1, VisibilityOverride.AUTO);
        var another = course("NT118-A", "Mạng máy tính", 2, VisibilityOverride.AUTO);
        course("NT118-C", "Private", 2, VisibilityOverride.FORCE_PRIVATE);
        var otherTerm = ClassEnrollmentPolicyTest.configuredSemester();
        otherTerm.setName("Other term " + UUID.randomUUID().toString().substring(0, 12));
        otherTerm = semesters.save(otherTerm);
        course(otherTerm, "NT118-0", "Other term", 2, VisibilityOverride.AUTO);
        schedules.save(ClassSchedule.builder().courseClass(first).dayOfWeek(2)
                .startDate(LocalDate.of(2026, 12, 8)).endDate(LocalDate.of(2026, 12, 29))
                .startTime(LocalTime.of(8, 0)).endTime(LocalTime.of(10, 0)).build());
        add(first, student, false).andExpect(status().isOk());
        now.set(OPEN.minusSeconds(1));
        catalog(student, "nt118").andExpect(jsonPath("$.data").isEmpty());
        now.set(OPEN);
        catalog(student, "NT118").andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].id").value(another.getId().toString()))
                .andExpect(jsonPath("$.data[1].id").value(first.getId().toString()))
                .andExpect(jsonPath("$.data[1].full").value(true))
                .andExpect(jsonPath("$.data[1].enrolled").value(true))
                .andExpect(jsonPath("$.data[1].scheduleSummary").isNotEmpty())
                .andExpect(jsonPath("$.data[1].enrollmentOpenAt").value(OPEN.toString()))
                .andExpect(jsonPath("$.data[1].enrollmentCloseAt").value(CLOSE.toString()));
        catalog(student, "lập trình").andExpect(jsonPath("$.data.length()").value(1));
        catalog(student, "mai anh").andExpect(jsonPath("$.data.length()").value(2));
        catalog(student, "NT118%").andExpect(jsonPath("$.data").isEmpty());
        asAccount(get(CLASSES + "/open").param("q", "Other term"), student)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].semesterId").value(org.hamcrest.Matchers.hasItem(otherTerm.getId().toString())));

        now.set(CLOSE);
        catalog(student, "nt118").andExpect(jsonPath("$.data").isEmpty());
        leave(first, student).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(40034));
        detail(first, student).andExpect(jsonPath("$.data.canLeave").value(false));
    }

    @Test
    void forceOpenStopsAtArchiveCutoffAndArchivedClassRemainsInOwnList() throws Exception {
        var active = course("FORCE", "Force open", 2, VisibilityOverride.FORCE_PUBLIC);
        var archived = course("ARC", "Archived", 2, VisibilityOverride.AUTO);
        add(archived, student, false).andExpect(status().isOk());
        mvc.perform(put(ADMIN_CLASSES + "/{id}/archive", archived.getId()).with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk());
        now.set(CLOSE);
        catalog(student, "force").andExpect(jsonPath("$.data.length()").value(1));
        enroll(active, student).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.effectiveVisibility").value("PUBLIC"))
                .andExpect(jsonPath("$.data.canLeave").value(true));
        detail(active, student).andExpect(jsonPath("$.data.canLeave").value(true));
        detail(active, lecturer).andExpect(jsonPath("$.data.canLeave").value(false));
        detail(active, account(Role.ROLE_STUDENT, "Non member")).andExpect(status().isForbidden());
        asAccount(get(CLASSES).param("semesterId", semester.getId().toString()), student)
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[?(@.status == 'ARCHIVED')].canLeave").value(org.hamcrest.Matchers.contains(false)));
        asAccount(get(CLASSES).param("semesterId", UUID.randomUUID().toString()), student)
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").isEmpty());

        now.set(ARCHIVE);
        catalog(student, "force").andExpect(jsonPath("$.data").isEmpty());
        leave(active, student).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(40034));
        enroll(archived, student).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(40015));
        assertThat(members.countByCourseClassId(active.getId())).isEqualTo(1);
    }

    @Test
    void anEditWithoutVisibilityPreservesTheExplicitPrivateSetting() throws Exception {
        var course = course("PRIVATE-EDIT", "Private course", 2, VisibilityOverride.FORCE_PRIVATE);
        reassign(course, lecturer);

        assertThat(classes.findById(course.getId()).orElseThrow().getVisibilityOverride())
                .isEqualTo(VisibilityOverride.FORCE_PRIVATE);
        catalog(student, "PRIVATE-EDIT").andExpect(jsonPath("$.data").isEmpty());
    }

    @Test
    void studentCanSettleAnUnconfirmedLeaveWithoutChangingClassMembership() throws Exception {
        var course = course("LEAVE-KEY", "Keyed leave", 2, VisibilityOverride.AUTO);
        enroll(course, student).andExpect(status().isOk());
        UUID cancelled = UUID.randomUUID();
        String cancelPath = CLASSES + "/leave-requests/{id}/cancel";
        String leavePath = CLASSES + "/{id}/leave";

        asAccount(put(cancelPath, cancelled), lecturer).andExpect(status().isForbidden());
        asAccount(put(cancelPath, cancelled), student).andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value("CANCELLED"));
        asAccount(delete(leavePath, course.getId()).header("Idempotency-Key", cancelled), student)
                .andExpect(status().isConflict());
        assertThat(members.existsByCourseClassIdAndStudentId(course.getId(), student.getId())).isTrue();

        UUID applied = UUID.randomUUID();
        whileRequestIsBlocked(
                () -> asAccount(delete(leavePath, course.getId()).header("Idempotency-Key", applied), student)
                        .andExpect(status().isOk()),
                () -> asAccount(put(cancelPath, applied), student), () -> {})
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").value("APPLIED"));
        assertThat(members.existsByCourseClassIdAndStudentId(course.getId(), student.getId())).isFalse();

        var other = account(Role.ROLE_STUDENT, "Other class write actor");
        asAccount(put(cancelPath, applied), other).andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value("CANCELLED"));
    }

    @Test
    void lastSeatAllowsOneEnrollment() throws Exception {
        var course = course("LAST", "Last seat", 1, VisibilityOverride.AUTO);
        User second = account(Role.ROLE_STUDENT, "Second student");
        whileRequestIsBlocked(
                () -> enroll(course, student).andExpect(status().isOk()),
                () -> enroll(course, second), () -> {})
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(40904));
        assertThat(members.countByCourseClassId(course.getId())).isEqualTo(1);
        assertThat(members.existsByCourseClassIdAndStudentId(course.getId(), student.getId())).isTrue();
    }

    @Test
    void assignedLecturerAddsByStudentCodeAfterCloseAndKeepsTheClassPrivate() throws Exception {
        var course = course("TEACHER-ADD", "Teacher add", 2, VisibilityOverride.AUTO);
        now.set(CLOSE);
        enroll(course, student).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(40034));
        lecturerAdd(course, lecturer, " " + student.getStudentId().toLowerCase(java.util.Locale.ROOT) + " ")
                .andExpect(status().isOk());
        lecturerAdd(course, lecturer, student.getStudentId())
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(40008));
        detail(course, student).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.effectiveVisibility").value("PRIVATE"))
                .andExpect(jsonPath("$.data.canLeave").value(false));
        assertThat(members.countByCourseClassId(course.getId())).isEqualTo(1);
    }

    @Test
    void lecturerAddRejectsOtherLecturersLockedStudentsAndArchivedClasses() throws Exception {
        var course = course("TEACHER-GUARD", "Teacher permissions", 2, VisibilityOverride.FORCE_PRIVATE);
        var otherLecturer = account(Role.ROLE_LECTURER, "Other lecturer");
        lecturerAdd(course, otherLecturer, student.getStudentId())
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(40300));
        student.setStatus(UserStatus.LOCKED);
        users.save(student);
        lecturerAdd(course, lecturer, student.getStudentId())
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value(40401));
        lecturerAdd(course, lecturer, "SV0000000")
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value(40401));
        course.setStatus(ClassStatus.ARCHIVED);
        classes.save(course);
        lecturerAdd(course, lecturer, student.getStudentId())
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(40015));
        assertThat(members.countByCourseClassId(course.getId())).isZero();
    }

    @Test
    void twoLecturerAddsCannotBothTakeTheLastSeat() throws Exception {
        var course = course("TEACHER-CAP", "Teacher cap", 1, VisibilityOverride.FORCE_PRIVATE);
        var second = account(Role.ROLE_STUDENT, "Second student");
        now.set(CLOSE);
        whileRequestIsBlocked(
                () -> lecturerAdd(course, lecturer, student.getStudentId()).andExpect(status().isOk()),
                () -> lecturerAdd(course, lecturer, second.getStudentId()), () -> {})
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(40904));
        assertThat(members.countByCourseClassId(course.getId())).isEqualTo(1);
    }

    @Test
    void checksClockAfterAcquiringClassLock() throws Exception {
        var course = course("CLOCK", "Clock after lock", 2, VisibilityOverride.AUTO);
        whileRequestIsBlocked(
                () -> classes.findForUpdateById(course.getId()).orElseThrow(),
                () -> enroll(course, student), () -> now.set(CLOSE))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(40034));
        assertThat(members.countByCourseClassId(course.getId())).isZero();
    }

    @Test
    void checksCutoffAgainAfterWaitingForAttendanceSessionLock() throws Exception {
        var course = course("SESSION-LOCK", "Attendance lock", 2, VisibilityOverride.AUTO);
        // Keep the fixture open for expiry jobs in other Spring test contexts.
        var session = sessions.save(AttendanceSession.builder().courseClass(course).createdAt(OPEN)
                .occurrenceKey("fixture/" + UUID.randomUUID()).scheduledEndAt(Instant.parse("2099-01-01T00:00:00Z"))
                .status(SessionStatus.OPEN).build());
        whileRequestIsBlocked(
                () -> sessions.findForUpdateById(session.getId()).orElseThrow(),
                () -> enroll(course, student), () -> now.set(CLOSE))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(40034));
        assertThat(members.countByCourseClassId(course.getId())).isZero();

        now.set(OPEN);
        enroll(course, student).andExpect(status().isOk());
        whileRequestIsBlocked(
                () -> sessions.findForUpdateById(session.getId()).orElseThrow(),
                () -> leave(course, student), () -> now.set(CLOSE))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(40034));
        assertThat(members.countByCourseClassId(course.getId())).isEqualTo(1);
    }

    @Test
    void enrolmentWaitsForCapacityChangeAndDeletion() throws Exception {
        var change = course("CAP", "Change capacity", 2, VisibilityOverride.AUTO);
        add(change, account(Role.ROLE_STUDENT, "First seat"), false).andExpect(status().isOk());
        String capacity = """
                {"semesterId":"%s","lecturerId":"%s","code":"CAP","name":"Change capacity","maxStudents":1}
                """.formatted(semester.getId(), lecturer.getId());
        whileRequestIsBlocked(() -> mvc.perform(put(ADMIN_CLASSES + "/{id}", change.getId())
                        .with(user("admin").roles("ADMIN")).contentType(MediaType.APPLICATION_JSON).content(capacity))
                        .andExpect(status().isOk()),
                () -> enroll(change, student), () -> {})
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(40904));
        assertThat(members.countByCourseClassId(change.getId())).isEqualTo(1);

        var deleted = course("DELETE", "Delete empty", 1, VisibilityOverride.AUTO);
        whileRequestIsBlocked(() -> mvc.perform(delete(ADMIN_CLASSES + "/{id}", deleted.getId())
                        .with(user("admin").roles("ADMIN"))).andExpect(status().isOk()),
                () -> enroll(deleted, student), () -> {})
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value(40402));
        assertThat(classes.existsById(deleted.getId())).isFalse();
        assertThat(members.countByCourseClassId(deleted.getId())).isZero();
    }

    @Test
    void formerLecturerCannotDeleteAnAssignmentAfterWaitingForReassignment() throws Exception {
        var course = course("REASSIGN", "Reassign lecturer", 2, VisibilityOverride.AUTO);
        var replacement = account(Role.ROLE_LECTURER, "New lecturer");
        var assignment = assignments.save(Assignment.builder().courseClass(course).title("Exam").deadline(CLOSE).build());
        String updatedClass = """
                {"semesterId":"%s","lecturerId":"%s","code":"REASSIGN","name":"Reassign lecturer","maxStudents":2}
                """.formatted(semester.getId(), replacement.getId());

        whileRequestIsBlocked(() -> mvc.perform(put(ADMIN_CLASSES + "/{id}", course.getId())
                        .with(user("admin").roles("ADMIN")).contentType(MediaType.APPLICATION_JSON).content(updatedClass))
                        .andExpect(status().isOk()),
                () -> asAccount(delete(CLASSES + "/{classId}/assignments/{assignmentId}", course.getId(), assignment.getId()), lecturer),
                () -> {}).andExpect(status().isForbidden());

        assertThat(assignments.existsById(assignment.getId())).isTrue();
    }

    @Test
    void gradingUsesTheOwnerAfterTheClassLockIsReleased() throws Exception {
        var course = course("OWNER-GRADE", "Grade ownership", 2, VisibilityOverride.AUTO);
        var replacement = account(Role.ROLE_LECTURER, "New lecturer");
        var assignment = assignments.save(Assignment.builder().courseClass(course).title("Exam").deadline(CLOSE).build());
        add(course, student, false).andExpect(status().isOk());
        var submission = submissions.save(Submission.builder().assignment(assignment).student(student)
                .fileUrl("https://example.test/answer.pdf").score(9.0).feedback("Initial grade").build());
        var grade = put("/api/v1/assignments/{id}/submissions/{studentId}/grade", assignment.getId(), student.getId())
                .contentType(MediaType.APPLICATION_JSON).content("{\"score\":8,\"feedback\":\"Updated grade\"}");

        whileRequestIsBlocked(() -> reassign(course, replacement), () -> asAccount(grade, lecturer), () -> {})
                .andExpect(status().isForbidden());
        assertThat(submissions.findById(submission.getId()).orElseThrow().getScore()).isEqualTo(9.0);
        assertThat(submissions.findById(submission.getId()).orElseThrow().getFeedback()).isEqualTo("Initial grade");
        asAccount(put("/api/v1/assignments/{id}/submissions/{studentId}/grade", assignment.getId(), student.getId())
                .contentType(MediaType.APPLICATION_JSON).content("{\"score\":8,\"feedback\":\"Updated grade\"}"), replacement)
                .andExpect(status().isOk());
        assertThat(submissions.findById(submission.getId()).orElseThrow().getScore()).isEqualTo(8.0);
    }

    @Test
    void materialDeletionUsesTheOwnerAfterTheClassLockIsReleased() throws Exception {
        var course = course("OWNER-MATERIAL", "Material ownership", 2, VisibilityOverride.AUTO);
        var replacement = account(Role.ROLE_LECTURER, "New lecturer");
        var material = materials.save(Material.builder().courseClass(course).title("Notice")
                .fileType("ANNOUNCEMENT").fileUrl("").build());
        String url = CLASSES + "/{id}/materials/{materialId}";

        whileRequestIsBlocked(() -> reassign(course, replacement),
                () -> asAccount(delete(url, course.getId(), material.getId()), lecturer), () -> {})
                .andExpect(status().isForbidden());
        assertThat(materials.existsById(material.getId())).isTrue();
        asAccount(delete(url, course.getId(), material.getId()), replacement).andExpect(status().isOk());
        assertThat(materials.existsById(material.getId())).isFalse();
    }

    @Test
    void attendanceMarkAndCloseUseTheOwnerAfterTheClassLockIsReleased() throws Exception {
        var course = course("OWNER-ATTENDANCE", "Attendance ownership", 2, VisibilityOverride.AUTO);
        var replacement = account(Role.ROLE_LECTURER, "New lecturer");
        add(course, student, false).andExpect(status().isOk());
        var session = openSession(course);
        String markUrl = "/api/v1/attendance-sessions/{id}/students/{studentId}";
        String closeUrl = "/api/v1/attendance-sessions/{id}/close";

        whileRequestIsBlocked(() -> reassign(course, replacement),
                () -> asAccount(put(markUrl, session.getId(), student.getId()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"PRESENT\"}"), lecturer), () -> {})
                .andExpect(status().isForbidden());
        assertThat(records.findBySessionIdAndStudentId(session.getId(), student.getId())).isEmpty();
        asAccount(put(markUrl, session.getId(), student.getId()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"PRESENT\"}"), replacement).andExpect(status().isOk());

        whileRequestIsBlocked(() -> reassign(course, lecturer),
                () -> asAccount(put(closeUrl, session.getId()), replacement), () -> {})
                .andExpect(status().isForbidden());
        assertThat(sessions.findById(session.getId()).orElseThrow().getStatus()).isEqualTo(SessionStatus.OPEN);
        asAccount(put(closeUrl, session.getId()), lecturer).andExpect(status().isOk());
        assertThat(records.findBySessionIdAndStudentId(session.getId(), student.getId()).orElseThrow().getStatus())
                .isEqualTo(AttendanceStatus.PRESENT);
    }

    @Test
    void withdrawalPreservesAttendanceEligibilityWhenTheOpenSessionCloses() throws Exception {
        var course = course("OPEN-WITHDRAW", "Withdrawal during open attendance", 2, VisibilityOverride.AUTO);
        var present = account(Role.ROLE_STUDENT, "Present student");
        enroll(course, student).andExpect(status().isOk());
        enroll(course, present).andExpect(status().isOk());
        var session = openSession(course);
        attendance.updateStudent(session.getId(), present.getId(), AttendanceStatus.PRESENT, lecturer.getId());

        leave(course, student).andExpect(status().isOk());
        leave(course, present).andExpect(status().isOk());
        assertThat(members.countByCourseClassId(course.getId())).isZero();
        assertThat(sessions.findById(session.getId()).orElseThrow().getStatus()).isEqualTo(SessionStatus.OPEN);

        now.set(OPEN.plusSeconds(1));
        var snapshot = attendance.closeSession(session.getId(), lecturer.getId());
        assertThat(snapshot.getAbsentCount()).isEqualTo(1);
        assertThat(snapshot.getPresentCount()).isEqualTo(1);
        enroll(course, student).andExpect(status().isOk());
        assertThat(sessions.countEligibleClosedSessions(course.getId(), student.getId())).isEqualTo(1);
        assertThat(records.findBySessionIdAndStudentId(session.getId(), student.getId()).orElseThrow().getStatus())
                .isEqualTo(AttendanceStatus.ABSENT);
    }

    @Test
    void rejoiningBeforeAttendanceClosesAllowsCheckInAndRetainsManualMarks() throws Exception {
        var course = course("OPEN-REJOIN", "Rejoin during open attendance", 2, VisibilityOverride.AUTO);
        var manuallyAbsent = account(Role.ROLE_STUDENT, "Marked absent");
        enroll(course, student).andExpect(status().isOk());
        enroll(course, manuallyAbsent).andExpect(status().isOk());
        var session = openSession(course);
        attendance.updateStudent(session.getId(), manuallyAbsent.getId(), AttendanceStatus.ABSENT, lecturer.getId());

        leave(course, student).andExpect(status().isOk());
        leave(course, manuallyAbsent).andExpect(status().isOk());
        enroll(course, student).andExpect(status().isOk());
        enroll(course, manuallyAbsent).andExpect(status().isOk());

        assertThat(attendance.getLiveSession(session.getId(), lecturer.getId()).getPendingCount()).isEqualTo(1);
        attendance.checkIn(student.getId(), new AttendanceCheckInRequest(session.getId(), "rejoined-device",
                new AttendanceLocationRequest(10.87, 106.80, 5.0, false, 0L)));
        assertThat(records.findBySessionIdAndStudentId(session.getId(), manuallyAbsent.getId()).orElseThrow().getManuallyUpdatedBy())
                .isEqualTo(lecturer.getId());
        var snapshot = attendance.closeSession(session.getId(), lecturer.getId());
        assertThat(snapshot.getPresentCount()).isEqualTo(1);
        assertThat(snapshot.getAbsentCount()).isEqualTo(1);
    }

    @Test
    void leavingOrAdminRemovalPreservesGradesSubmissionsAndAttendanceAfterReenrollment() throws Exception {
        var course = course("HISTORY", "Learning history", 1, VisibilityOverride.AUTO);
        User second = account(Role.ROLE_STUDENT, "Extra seat");
        enroll(course, student).andExpect(status().isOk());
        add(course, second, true).andExpect(status().isOk());
        enroll(course, student).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(40008));
        var assignment = assignments.save(Assignment.builder().courseClass(course).title("Exam")
                .deadline(CLOSE).build());
        var submission = submissions.save(Submission.builder().assignment(assignment).student(student)
                .fileUrl("https://example.test/answer.pdf").score(9.0).feedback("Good").build());
        var session = sessions.save(AttendanceSession.builder().courseClass(course).createdAt(OPEN)
                .occurrenceKey("fixture/" + UUID.randomUUID()).scheduledEndAt(Instant.parse("2099-12-08T02:00:00Z")).closedAt(CLOSE).status(SessionStatus.CLOSED).build());
        var presence = records.save(AttendanceRecord.builder().session(session).student(student)
                .status(AttendanceStatus.PRESENT).build());

        leave(course, student).andExpect(status().isOk());
        leave(course, student).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value(40406));
        catalog(student, "history").andExpect(jsonPath("$.data[0].full").value(true))
                .andExpect(jsonPath("$.data[0].enrolled").value(false));
        remove(course, second).andExpect(status().isOk());
        catalog(student, "history").andExpect(jsonPath("$.data[0].full").value(false));

        enroll(course, student).andExpect(status().isOk()).andExpect(jsonPath("$.data.progress").value(100));
        remove(course, student).andExpect(status().isOk());
        detail(course, student).andExpect(status().isForbidden());
        mvc.perform(delete(ADMIN_CLASSES + "/{id}", course.getId()).with(user("admin").roles("ADMIN")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(40000));
        enroll(course, student).andExpect(status().isOk());
        detail(course, student).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.attendanceRecords[0].status").value("PRESENT"))
                .andExpect(jsonPath("$.data.assignments[0].score").value(9.0));
        assertThat(submissions.findByAssignmentIdAndStudentId(assignment.getId(), student.getId()).orElseThrow().getId())
                .isEqualTo(submission.getId());
        assertThat(records.findBySessionIdAndStudentId(session.getId(), student.getId()).orElseThrow().getId())
                .isEqualTo(presence.getId());
    }

    private ResultActions whileRequestIsBlocked(ThrowingRunnable first, ThrowingRequest second, Runnable beforeUnlock) throws Exception {
        try (var executor = Executors.newSingleThreadExecutor()) {
            var attempt = transactions.execute(tx -> {
                try {
                    first.run();
                    int blocker = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
                    var started = new CountDownLatch(1);
                    var result = executor.submit(() -> {
                        started.countDown();
                        return second.run();
                    });
                    assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                    boolean blocked = false;
                    while (System.nanoTime() < deadline && !result.isDone()) {
                        blocked = Boolean.TRUE.equals(jdbc.queryForObject("""
                                select exists (
                                    select 1 from (select distinct pid from pg_locks where not granted) waiting
                                    where ? = any(pg_blocking_pids(waiting.pid))
                                )
                                """, Boolean.class, blocker));
                        if (blocked) {
                            break;
                        }
                        Thread.sleep(20);
                    }
                    assertThat(blocked).as("The second request waits on the first PostgreSQL transaction").isTrue();
                    beforeUnlock.run();
                    return result;
                } catch (Exception error) {
                    throw new AssertionError(error);
                }
            });
            return attempt.get(10, TimeUnit.SECONDS);
        }
    }

    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    private interface ThrowingRequest {
        ResultActions run() throws Exception;
    }

    private User account(Role role, String name) {
        return transactions.execute(tx -> {
            var account = User.builder().email(UUID.randomUUID() + "@enrollment.example.test")
                    .fullName(name).passwordHash("fixture").role(role).build();
            academicCodes.issue(account, role == Role.ROLE_STUDENT ? "major-information-systems" : "faculty-information-systems",
                    Instant.parse("2092-01-01T00:00:00Z"));
            return users.save(account);
        });
    }

    private CourseClass course(String code, String name, int capacity, VisibilityOverride visibility) {
        return course(semester, code, name, capacity, visibility);
    }

    private CourseClass course(Semester term, String code, String name, int capacity, VisibilityOverride visibility) {
        return classes.save(CourseClass.builder().academicSemester(term).semester(term.getName())
                .code(code).name(name).lecturer(lecturer).inviteCode(UUID.randomUUID().toString().substring(0, 12))
                .maxStudents(capacity).visibilityOverride(visibility).build());
    }

    private void reassign(CourseClass course, User replacement) throws Exception {
        String updated = """
                {"semesterId":"%s","lecturerId":"%s","code":"%s","name":"%s","maxStudents":%d}
                """.formatted(semester.getId(), replacement.getId(), course.getCode(), course.getName(), course.getMaxStudents());
        mvc.perform(put(ADMIN_CLASSES + "/{id}", course.getId()).with(user("admin").roles("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON).content(updated))
                .andExpect(status().isOk());
    }

    private AttendanceSession openSession(CourseClass course) {
        return sessions.save(AttendanceSession.builder().courseClass(course).createdAt(OPEN)
                .occurrenceKey("fixture/" + UUID.randomUUID()).scheduledEndAt(Instant.parse("2099-12-08T02:00:00Z"))
                .latitude(10.87).longitude(106.80).build());
    }

    private ResultActions catalog(User account, String query) throws Exception {
        return asAccount(get(CLASSES + "/open").param("semesterId", semester.getId().toString()).param("q", query), account)
                .andExpect(status().isOk());
    }

    private ResultActions detail(CourseClass course, User account) throws Exception {
        return asAccount(get(CLASSES + "/{id}", course.getId()), account);
    }

    private ResultActions enroll(CourseClass course, User account) throws Exception {
        return asAccount(post(CLASSES + "/{id}/enroll", course.getId()), account);
    }

    private ResultActions lecturerAdd(CourseClass course, User lecturerAccount, String studentCode) throws Exception {
        return asAccount(post(CLASSES + "/{id}/members", course.getId())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"studentCode\":\"%s\"}".formatted(studentCode)), lecturerAccount);
    }

    private ResultActions leave(CourseClass course, User account) throws Exception {
        return asAccount(delete(CLASSES + "/{id}/leave", course.getId()), account);
    }

    private ResultActions add(CourseClass course, User account, boolean overCapacity) throws Exception {
        return mvc.perform(post(ADMIN_CLASSES + "/{id}/members", course.getId()).with(user("admin").roles("ADMIN"))
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"studentId":"%s","allowOverCapacity":%s}
                        """.formatted(account.getId(), overCapacity)));
    }

    private ResultActions remove(CourseClass course, User account) throws Exception {
        return mvc.perform(delete(ADMIN_CLASSES + "/{id}/members/{studentId}", course.getId(), account.getId())
                .with(user("admin").roles("ADMIN")));
    }

    private ResultActions asAccount(MockHttpServletRequestBuilder request, User account) throws Exception {
        return mvc.perform(request.with(user(new CustomUserDetails(account))));
    }
}
