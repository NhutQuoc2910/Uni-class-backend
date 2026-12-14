package vn.edu.uit.edulens.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import vn.edu.uit.edulens.dto.request.*;
import vn.edu.uit.edulens.dto.response.*;
import vn.edu.uit.edulens.entity.*;
import vn.edu.uit.edulens.entity.enums.AttendanceStatus;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.entity.enums.SessionStatus;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.*;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class LecturerFlowServiceTest {

    @Mock
    private CourseClassRepository courseClassRepository;
    @Mock
    private ClassMemberRepository classMemberRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private MaterialRepository materialRepository;
    @Mock
    private AssignmentRepository assignmentRepository;
    @Mock
    private SubmissionRepository submissionRepository;
    @Mock
    private AttendanceSessionRepository attendanceSessionRepository;
    @Mock
    private AttendanceRecordRepository attendanceRecordRepository;

    @Mock private ClassScheduleRepository classScheduleRepository;
    @Mock private ScheduleExceptionRepository scheduleExceptionRepository;
    private ClassService classService;

    private AssignmentService assignmentService;

    @InjectMocks
    private AttendanceService attendanceService;

    private UUID lecturerId;
    private UUID classId;
    private UUID student1Id;
    private UUID student2Id;
    private User lecturer;
    private User student1;
    private User student2;
    private CourseClass activeClass;

    @Mock
    private FileAccessService fileAccess;

    @BeforeEach
    void setUp() {
        ClassAccessService classAccess = new ClassAccessService(classMemberRepository);
        classService = new ClassService(courseClassRepository, classMemberRepository,
                materialRepository, assignmentRepository, submissionRepository, attendanceSessionRepository,
                attendanceRecordRepository, classAccess, fileAccess, Clock.systemUTC());
        org.springframework.test.util.ReflectionTestUtils.setField(classService, "classScheduleRepository", classScheduleRepository);
        org.springframework.test.util.ReflectionTestUtils.setField(classService, "scheduleExceptions", scheduleExceptionRepository);
        assignmentService = new AssignmentService(assignmentRepository, submissionRepository, userRepository,
                courseClassRepository, classMemberRepository, classAccess, fileAccess);
        lecturerId = UUID.randomUUID();
        classId = UUID.randomUUID();
        student1Id = UUID.randomUUID();
        student2Id = UUID.randomUUID();

        lecturer = User.builder()
                .id(lecturerId)
                .fullName("TS. Trần Minh Khoa")
                .email("khoatm@uit.edu.vn")
                .role(Role.ROLE_LECTURER)
                .build();

        student1 = User.builder()
                .id(student1Id)
                .fullName("Nguyễn Văn An")
                .email("22520001@gm.uit.edu.vn")
                .role(Role.ROLE_STUDENT)
                .build();

        student2 = User.builder()
                .id(student2Id)
                .fullName("Lê Thị Bình")
                .email("22520045@gm.uit.edu.vn")
                .role(Role.ROLE_STUDENT)
                .build();

        activeClass = CourseClass.builder()
                .id(classId)
                .code("NT118.Q11")
                .name("Phát triển ứng dụng trên thiết bị di động")
                .semester("HK1 2026-2027")
                .room("P.B1.12")
                .inviteCode("K7M-2QX")
                .lecturer(lecturer)
                .status(ClassStatus.ACTIVE)
                .createdAt(Instant.now())
                .build();
    }

    @Test
    void adminArchiveReadsClassLabelUnderTheSameLockAsSemesterRename() {
        var archive = new AdminClassArchiveService(courseClassRepository, classMemberRepository,
                attendanceSessionRepository, Clock.systemUTC(), userRepository, mock(AdminAuditService.class));
        activeClass.setSemester("HK1 2026-2027 renamed");
        when(courseClassRepository.findForUpdateById(classId)).thenReturn(Optional.of(activeClass));
        var archived = archive.archive(UUID.randomUUID(), classId);
        assertEquals(ClassStatus.ARCHIVED, archived.status());
        assertEquals("HK1 2026-2027 renamed", archived.semester());
        assertEquals(ClassStatus.ARCHIVED, activeClass.getStatus());
    }

    @Test
    @DisplayName("Giảng viên xem thành viên và Admin gỡ sinh viên khỏi lớp")
    void getClassMembersAndRemove_Success() {
        student1.setStudentId("SV2606003");
        ClassMember cm1 = ClassMember.builder().id(UUID.randomUUID()).courseClass(activeClass).student(student1).build();
        ClassMember cm2 = ClassMember.builder().id(UUID.randomUUID()).courseClass(activeClass).student(student2).build();

        AttendanceSession s1 = AttendanceSession.builder().id(UUID.randomUUID()).courseClass(activeClass).status(SessionStatus.CLOSED).build();
        AttendanceSession s2 = AttendanceSession.builder().id(UUID.randomUUID()).courseClass(activeClass).status(SessionStatus.CLOSED).build();

        AttendanceRecord r1 = AttendanceRecord.builder().session(s1).student(student1).status(AttendanceStatus.PRESENT).build();
        AttendanceRecord r2 = AttendanceRecord.builder().session(s2).student(student1).status(AttendanceStatus.PRESENT).build();

        Assignment a1 = Assignment.builder()
                .id(UUID.randomUUID())
                .courseClass(activeClass)
                .title("Lab 1")
                .deadline(Instant.now().minus(1, ChronoUnit.DAYS))
                .build();

        Submission sub1 = Submission.builder()
                .id(UUID.randomUUID())
                .assignment(a1)
                .student(student1)
                .fileUrl("https://uit.edu.vn/lab1.pdf")
                .score(9.0)
                .submittedAt(Instant.now().minus(2, ChronoUnit.DAYS))
                .build();

        when(courseClassRepository.findById(classId)).thenReturn(Optional.of(activeClass));
        when(classMemberRepository.findByCourseClassId(classId)).thenReturn(List.of(cm1, cm2));
        when(attendanceSessionRepository.findByCourseClassIdOrderByCreatedAtDesc(classId)).thenReturn(List.of(s1, s2));
        when(assignmentRepository.findByCourseClassIdOrderByDeadlineAsc(classId)).thenReturn(List.of(a1));

        when(attendanceRecordRepository.findBySessionIdAndStudentId(s1.getId(), student1Id)).thenReturn(Optional.of(r1));
        when(attendanceRecordRepository.findBySessionIdAndStudentId(s2.getId(), student1Id)).thenReturn(Optional.of(r2));
        when(attendanceRecordRepository.findBySessionIdAndStudentId(s1.getId(), student2Id)).thenReturn(Optional.empty());
        when(attendanceRecordRepository.findBySessionIdAndStudentId(s2.getId(), student2Id)).thenReturn(Optional.empty());

        when(submissionRepository.findByAssignmentIdAndStudentId(a1.getId(), student1Id)).thenReturn(Optional.of(sub1));
        when(submissionRepository.findByAssignmentIdAndStudentId(a1.getId(), student2Id)).thenReturn(Optional.empty());

        List<ClassMemberItemResponse> members = classService.getClassMembers(classId, lecturerId);

        assertEquals(2, members.size());
        ClassMemberItemResponse m1 = members.get(0);
        assertEquals("SV2606003", m1.getStudentCode());
        assertEquals(100, m1.getAttendanceRate());
        assertEquals(0, m1.getAbsentSessions());
        assertEquals(1, m1.getSubmittedAssignments());
        assertEquals(9.0, m1.getAverageScore());

        ClassMemberItemResponse m2 = members.get(1);
        assertNull(m2.getStudentCode());
        assertEquals(0, m2.getAttendanceRate());
        assertEquals(2, m2.getAbsentSessions());
        assertEquals(0, m2.getSubmittedAssignments());
        assertNull(m2.getAverageScore());

        when(classMemberRepository.findByCourseClassIdAndStudentId(classId, student2Id)).thenReturn(Optional.of(cm2));
        when(courseClassRepository.findForUpdateById(classId)).thenReturn(Optional.of(activeClass));
        var roster = new ClassRosterService(courseClassRepository, classMemberRepository, mock(AttendanceService.class), userRepository);
        new AdminClassMemberService(roster, userRepository, mock(AdminAuditService.class)).remove(UUID.randomUUID(), classId, student2Id);
        verify(classMemberRepository, times(1)).delete(cm2);
    }

    @Test
    @DisplayName("createMaterial: Tạo tài liệu mới và chặn thao tác khi lớp đã lưu trữ (CLASS_ARCHIVED)")
    void createMaterial_ActiveAndArchivedCheck() {
        when(courseClassRepository.findForUpdateById(classId)).thenReturn(Optional.of(activeClass));
        when(materialRepository.save(any(Material.class))).thenAnswer(inv -> inv.getArgument(0));

        CreateMaterialRequest req = CreateMaterialRequest.builder()
                .title("Slide Chương 3 - Navigation")
                .fileUrl("content://edulens/materials/ch3_nav.pdf")
                .fileType("PDF")
                .build();

        ClassDetailResponse.MaterialItem item = classService.createMaterial(classId, lecturerId, req);
        assertNotNull(item);
        assertEquals("Slide Chương 3 - Navigation", item.getTitle());
        assertEquals("PDF", item.getFileType());

        activeClass.setStatus(ClassStatus.ARCHIVED);
        AppException ex = assertThrows(AppException.class, () -> classService.createMaterial(classId, lecturerId, req));
        assertEquals(ErrorCode.CLASS_ARCHIVED, ex.getErrorCode());
    }

    @Test
    void classStatisticsBeforeFirstAttendanceUsesScheduledOccurrencesNot100Percent() {
        var first = java.time.LocalDate.of(2026, 1, 5);
        var schedule = ClassSchedule.builder().id(UUID.randomUUID()).dayOfWeek(1)
                .startDate(first).endDate(first.plusWeeks(2)).build();
        var cancelled = ScheduleException.builder().id(UUID.randomUUID()).classSchedule(schedule)
                .originalDate(first.plusWeeks(1))
                .exceptionType(vn.edu.uit.edulens.entity.enums.ScheduleExceptionType.CANCELLED)
                .status(vn.edu.uit.edulens.entity.enums.ScheduleExceptionStatus.PUBLISHED).build();
        var makeup = ScheduleException.builder().id(UUID.randomUUID()).occurrenceDate(first.plusDays(2))
                .exceptionType(vn.edu.uit.edulens.entity.enums.ScheduleExceptionType.MAKEUP)
                .status(vn.edu.uit.edulens.entity.enums.ScheduleExceptionStatus.PUBLISHED).build();
        when(courseClassRepository.findById(classId)).thenReturn(Optional.of(activeClass));
        when(classMemberRepository.findByCourseClassId(classId)).thenReturn(List.of(
                ClassMember.builder().courseClass(activeClass).student(student1).build()));
        when(classScheduleRepository.findByCourseClassId(classId)).thenReturn(List.of(schedule));
        when(scheduleExceptionRepository.findByCourseClassIdOrderByOriginalDateDesc(classId))
                .thenReturn(List.of(cancelled, makeup));
        var stats = classService.getClassStatistics(classId, lecturerId);
        assertEquals(3, stats.getPlannedSessions());
        assertEquals(0, stats.getCompletedAttendanceSessions());
        assertEquals(0, stats.getRecordedAttendanceCount());
        assertEquals(0, stats.getAttendanceRate());
        assertEquals(0, stats.getWarningAbsentCount());
        assertEquals(0, stats.getScoredCount());
    }

    @Test
    @DisplayName("getClassStatistics: Tính cảnh báo vắng >20% và phổ điểm 6 cột (0-2, 2-4, 4-6, 6-8, 8-9, 9-10)")
    void getClassStatistics_ComputesWarningAndScoreBuckets() {
        ClassMember cm1 = ClassMember.builder().id(UUID.randomUUID()).courseClass(activeClass).student(student1).build();
        ClassMember cm2 = ClassMember.builder().id(UUID.randomUUID()).courseClass(activeClass).student(student2).build();

        AttendanceSession s1 = AttendanceSession.builder().id(UUID.randomUUID()).courseClass(activeClass).status(SessionStatus.CLOSED).build();
        AttendanceRecord r1 = AttendanceRecord.builder().session(s1).student(student1).status(AttendanceStatus.PRESENT).build();

        Assignment a1 = Assignment.builder().id(UUID.randomUUID()).courseClass(activeClass).title("Lab 1").build();
        Submission sub1 = Submission.builder().id(UUID.randomUUID()).assignment(a1).student(student1).score(9.5).build();
        Submission sub2 = Submission.builder().id(UUID.randomUUID()).assignment(a1).student(student2).score(7.5).build();

        when(courseClassRepository.findById(classId)).thenReturn(Optional.of(activeClass));
        when(classMemberRepository.findByCourseClassId(classId)).thenReturn(List.of(cm1, cm2));
        when(attendanceSessionRepository.findByCourseClassIdOrderByCreatedAtDesc(classId)).thenReturn(List.of(s1));
        when(assignmentRepository.findByCourseClassIdOrderByDeadlineAsc(classId)).thenReturn(List.of(a1));

        when(attendanceRecordRepository.findBySessionIdAndStudentId(s1.getId(), student1Id)).thenReturn(Optional.of(r1));
        when(attendanceRecordRepository.findBySessionIdAndStudentId(s1.getId(), student2Id)).thenReturn(Optional.empty());

        when(submissionRepository.findByAssignmentIdAndStudentId(a1.getId(), student1Id)).thenReturn(Optional.of(sub1));
        when(submissionRepository.findByAssignmentIdAndStudentId(a1.getId(), student2Id)).thenReturn(Optional.of(sub2));

        when(classScheduleRepository.findByCourseClassId(classId)).thenReturn(List.of(ClassSchedule.builder()
                .id(UUID.randomUUID()).dayOfWeek(1).startDate(java.time.LocalDate.of(2026, 1, 5))
                .endDate(java.time.LocalDate.of(2026, 1, 5)).build()));
        ClassStatisticsResponse stats = classService.getClassStatistics(classId, lecturerId);
        assertEquals(1, stats.getPlannedSessions());
        assertEquals(1, stats.getCompletedAttendanceSessions());

        assertEquals(2, stats.getEnrolledCount());
        assertEquals(50, stats.getAttendanceRate());
        assertEquals(1, stats.getWarningAbsentCount());
        assertEquals("Lê Thị Bình", stats.getWarningStudents().get(0).getFullName());
        assertEquals(8.5, stats.getAverageScore(), 0.001);
        assertEquals(6, stats.getScoreDistribution().size());
        assertEquals("6-8", stats.getScoreDistribution().get(3).getLabel());
        assertEquals(1, stats.getScoreDistribution().get(3).getCount());
        assertEquals("9-10", stats.getScoreDistribution().get(5).getLabel());
        assertEquals(1, stats.getScoreDistribution().get(5).getCount());
    }

    @ParameterizedTest
    @ValueSource(strings = {"2030-12-14 23:59:00", "2030-12-14T23:59:00"})
    void createAssignmentKeepsTheSelectedVietnameseDeadline(String deadline) {
        when(courseClassRepository.findForUpdateById(classId)).thenReturn(Optional.of(activeClass));
        when(assignmentRepository.save(any(Assignment.class))).thenAnswer(inv -> inv.getArgument(0));
        var request = CreateAssignmentRequest.builder().title("Bài tập")
                .deadline(deadline).build();

        var created = assignmentService.createAssignment(classId, lecturerId, request);

        assertEquals("2030-12-14T16:59:00Z", created.getDueDate());
        verify(assignmentRepository).save(argThat(saved ->
                Instant.parse("2030-12-14T16:59:00Z").equals(saved.getDeadline())));
    }

    @Test
    @DisplayName("createAssignment, getAssignmentSubmissions & gradeSubmission: Tạo bài tập, thống kê nộp đúng hạn/trễ và chấm điểm")
    void assignmentCreateAndGradeFlow_Success() {
        when(courseClassRepository.findForUpdateById(classId)).thenReturn(Optional.of(activeClass));
        when(assignmentRepository.save(any(Assignment.class))).thenAnswer(inv -> inv.getArgument(0));

        CreateAssignmentRequest createReq = CreateAssignmentRequest.builder()
                .title("Bài tập 2: Thiết kế UI")
                .description("Thiết kế Figma & XML")
                .deadline("2026-11-15T23:59:00Z")
                .build();

        ClassDetailResponse.ClassAssignmentItem createdAssign = assignmentService.createAssignment(classId, lecturerId, createReq);
        assertNotNull(createdAssign);
        assertEquals("Bài tập 2: Thiết kế UI", createdAssign.getTitle());

        UUID assignmentId = createdAssign.getId();
        Instant deadline = Instant.parse("2026-11-15T23:59:00Z");
        Assignment assignmentEntity = Assignment.builder()
                .id(assignmentId)
                .courseClass(activeClass)
                .title("Bài tập 2: Thiết kế UI")
                .deadline(deadline)
                .build();

        ClassMember cm1 = ClassMember.builder().courseClass(activeClass).student(student1).build();
        ClassMember cm2 = ClassMember.builder().courseClass(activeClass).student(student2).build();

        Submission onTimeSub = Submission.builder()
                .id(UUID.randomUUID())
                .assignment(assignmentEntity)
                .student(student1)
                .fileUrl("content://edulens/sub1.zip")
                .submittedAt(deadline.minus(2, ChronoUnit.HOURS))
                .build();

        when(assignmentRepository.findById(assignmentId)).thenReturn(Optional.of(assignmentEntity));
        when(classMemberRepository.findByCourseClassId(classId)).thenReturn(List.of(cm1, cm2));
        when(submissionRepository.findByAssignmentId(assignmentId)).thenReturn(List.of(onTimeSub));

        AssignmentSubmissionListResponse listBefore = assignmentService.getAssignmentSubmissions(assignmentId, lecturerId);
        assertEquals(2, listBefore.getTotalStudents());
        assertEquals(1, listBefore.getSubmittedCount());
        assertEquals(1, listBefore.getOnTimeCount());
        assertEquals(0, listBefore.getLateCount());
        assertEquals(1, listBefore.getNotSubmittedCount());
        assertEquals(0, listBefore.getGradedCount());

        when(submissionRepository.findByAssignmentIdAndStudentId(assignmentId, student1Id)).thenReturn(Optional.of(onTimeSub));
        when(submissionRepository.save(any(Submission.class))).thenAnswer(inv -> inv.getArgument(0));
        when(assignmentRepository.findClassIdByAssignmentId(assignmentId)).thenReturn(Optional.of(classId));
        when(courseClassRepository.findForUpdateById(classId)).thenReturn(Optional.of(activeClass));

        GradeSubmissionRequest gradeReq = GradeSubmissionRequest.builder()
                .score(9.5)
                .feedback("Thiết kế xuất sắc, đúng chuẩn Material 3")
                .publishAll(true)
                .build();

        AssignmentSubmissionListResponse listAfter = assignmentService.gradeSubmission(assignmentId, student1Id, lecturerId, gradeReq);
        assertEquals(1, listAfter.getGradedCount());
        assertEquals(9.5, listAfter.getSubmissions().get(0).getScore());
        assertEquals("Thiết kế xuất sắc, đúng chuẩn Material 3", listAfter.getSubmissions().get(0).getFeedback());
    }

    @Test
    void absenceWarningUsesPlannedSessionsAndRequiresMoreThanTwentyPercent() {
        var start = java.time.LocalDate.of(2026, 1, 5);
        var schedule = ClassSchedule.builder().id(UUID.randomUUID()).dayOfWeek(1)
                .startDate(start).endDate(start.plusWeeks(14)).build();
        var closed = java.util.stream.IntStream.range(0, 4)
                .mapToObj(index -> AttendanceSession.builder().id(UUID.randomUUID()).status(SessionStatus.CLOSED).build())
                .toList();

        when(courseClassRepository.findById(classId)).thenReturn(Optional.of(activeClass));
        when(classScheduleRepository.findByCourseClassId(classId)).thenReturn(List.of(schedule), List.of());
        when(classMemberRepository.findByCourseClassId(classId)).thenReturn(List.of(
                ClassMember.builder().student(student1).build(),
                ClassMember.builder().student(student2).build()));
        when(attendanceSessionRepository.findByCourseClassIdOrderByCreatedAtDesc(classId)).thenReturn(closed);
        when(attendanceRecordRepository.findBySessionIdAndStudentId(closed.get(0).getId(), student1Id))
                .thenReturn(Optional.of(AttendanceRecord.builder().status(AttendanceStatus.PRESENT).build()));

        var stats = classService.getClassStatistics(classId, lecturerId);
        assertEquals(15, stats.getPlannedSessions());
        assertEquals(List.of(student2Id), stats.getWarningStudents().stream()
                .map(ClassMemberItemResponse::getStudentId).toList());
        assertEquals(0, classService.getClassStatistics(classId, lecturerId).getWarningAbsentCount());
    }

    @Test
    void longScheduleCountsWeeksWithoutMaterializingOccurrences() {
        var start = java.time.LocalDate.of(2000, 1, 3);
        var end = start.plusWeeks(10_000_000);
        when(classScheduleRepository.findByCourseClassId(classId)).thenReturn(List.of(ClassSchedule.builder()
                .id(UUID.randomUUID()).dayOfWeek(1).startDate(start).endDate(end).build()));
        assertEquals(10_000_001, classService.plannedSessionCount(classId));
    }

    @Test
    void closedSessionOutsideCurrentPlanStillCountsInClassStatistics() {
        var session = AttendanceSession.builder().id(UUID.randomUUID()).courseClass(activeClass)
                .status(SessionStatus.CLOSED).occurrenceKey("schedule/old/2026-01-01").build();
        when(courseClassRepository.findById(classId)).thenReturn(Optional.of(activeClass));
        when(classMemberRepository.findByCourseClassId(classId)).thenReturn(List.of(
                ClassMember.builder().courseClass(activeClass).student(student1).build()));
        when(attendanceSessionRepository.findByCourseClassIdOrderByCreatedAtDesc(classId)).thenReturn(List.of(session));
        when(attendanceRecordRepository.findBySessionIdAndStudentId(session.getId(), student1Id)).thenReturn(Optional.of(
                AttendanceRecord.builder().session(session).student(student1).status(AttendanceStatus.PRESENT).build()));
        when(classScheduleRepository.findByCourseClassId(classId)).thenReturn(List.of(ClassSchedule.builder()
                .id(UUID.randomUUID()).dayOfWeek(1).startDate(java.time.LocalDate.of(2026, 1, 5))
                .endDate(java.time.LocalDate.of(2026, 1, 5)).build()));
        var stats = classService.getClassStatistics(classId, lecturerId);
        assertEquals(1, stats.getPlannedSessions());
        assertEquals(1, stats.getCompletedAttendanceSessions());
        assertEquals(1, stats.getRecordedAttendanceCount());
        assertEquals(100, stats.getAttendanceRate());
    }

    @Test
    @DisplayName("openSession, getLiveSession & closeSession: Từ chối giảng viên không phụ trách lớp")
    void attendanceSessionActionsRejectNonOwnerLecturer() {
        UUID otherLecturerId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        when(courseClassRepository.findForUpdateById(classId)).thenReturn(Optional.of(activeClass));
        when(attendanceSessionRepository.findClassIdBySessionId(sessionId)).thenReturn(Optional.of(classId));

        assertEquals(ErrorCode.FORBIDDEN, assertThrows(AppException.class,
                () -> attendanceService.openSession(classId, null, otherLecturerId)).getErrorCode());
        assertEquals(ErrorCode.FORBIDDEN, assertThrows(AppException.class,
                () -> attendanceService.getLiveSession(sessionId, otherLecturerId)).getErrorCode());
        assertEquals(ErrorCode.FORBIDDEN, assertThrows(AppException.class,
                () -> attendanceService.closeSession(sessionId, otherLecturerId)).getErrorCode());
    }
}
