package vn.edu.uit.edulens.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import vn.edu.uit.edulens.dto.request.AttendanceCheckInRequest;
import vn.edu.uit.edulens.dto.request.AttendanceLocationRequest;
import vn.edu.uit.edulens.dto.request.SubmitAssignmentRequest;
import vn.edu.uit.edulens.dto.response.AssignmentDetailResponse;
import vn.edu.uit.edulens.dto.response.AttendanceCheckInResponse;
import vn.edu.uit.edulens.dto.response.ClassGradesResponse;
import vn.edu.uit.edulens.entity.*;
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
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AssignmentAndAttendanceServiceTest {

    @Mock
    private AssignmentRepository assignmentRepository;
    @Mock
    private SubmissionRepository submissionRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private AttendanceSessionRepository attendanceSessionRepository;
    @Mock
    private AttendanceRecordRepository attendanceRecordRepository;
    @Mock
    private ClassMemberRepository classMemberRepository;
    @Mock
    private CourseClassRepository courseClassRepository;
    @Mock
    private MaterialRepository materialRepository;

    private AssignmentService assignmentService;

    @InjectMocks
    private AttendanceService attendanceService;

    private ClassService classService;

    private UUID studentId;
    private UUID otherStudentId;
    private UUID classId;
    private UUID assignmentId;
    private UUID sessionId;
    private User lecturer;
    private User student;
    private User otherStudent;
    private CourseClass sampleClass;
    private Assignment sampleAssignment;
    private AttendanceSession openSession;

    @Mock
    private FileAccessService fileAccess;

    @BeforeEach
    void setUp() {
        ClassAccessService classAccess = new ClassAccessService(classMemberRepository);
        classService = new ClassService(courseClassRepository, classMemberRepository,
                materialRepository, assignmentRepository, submissionRepository, attendanceSessionRepository,
                attendanceRecordRepository, classAccess, fileAccess, Clock.systemUTC(), AttendanceSummaryFixtures.emptyService());
        assignmentService = new AssignmentService(assignmentRepository, submissionRepository, userRepository,
                courseClassRepository, classMemberRepository, classAccess, fileAccess);
        studentId = UUID.randomUUID();
        otherStudentId = UUID.randomUUID();
        classId = UUID.randomUUID();
        assignmentId = UUID.randomUUID();
        sessionId = UUID.randomUUID();

        lecturer = User.builder()
                .id(UUID.randomUUID())
                .fullName("ThS. Trần Minh Khoa")
                .role(Role.ROLE_LECTURER)
                .build();

        student = User.builder()
                .id(studentId)
                .fullName("Nguyễn Văn An")
                .role(Role.ROLE_STUDENT)
                .build();

        otherStudent = User.builder()
                .id(otherStudentId)
                .fullName("Trần Thị Bình")
                .role(Role.ROLE_STUDENT)
                .build();

        sampleClass = CourseClass.builder()
                .id(classId)
                .code("NT118.Q11")
                .name("Phát triển ứng dụng trên thiết bị di động")
                .semester("HK1 2026-2027")
                .room("B1.12")
                .lecturer(lecturer)
                .build();

        sampleAssignment = Assignment.builder()
                .id(assignmentId)
                .courseClass(sampleClass)
                .title("Bài tập 2: Thiết kế giao diện & Cấu trúc Dữ liệu")
                .description("Nộp source code zip hoặc file PDF thiết kế màn hình.")
                .deadline(Instant.now().plus(2, ChronoUnit.DAYS))
                .attachmentUrl("https://uit.edu.vn/spec.pdf")
                .build();

        openSession = AttendanceSession.builder()
                .id(sessionId)
                .courseClass(sampleClass)
                .occurrenceKey("test-occurrence").scheduledEndAt(Instant.now().plusSeconds(60))
                .latitude(10.8700)
                .longitude(106.8031)
                .radiusMeters(50.0)
                .status(SessionStatus.OPEN)
                .createdAt(Instant.now())
                .build();
    }

    @Test
    void removedStudentCannotReadOrResubmitTheirExistingSubmission() {
        SubmitAssignmentRequest request = new SubmitAssignmentRequest("https://uit.edu.vn/report.pdf", "report.pdf");
        Submission prior = Submission.builder().assignment(sampleAssignment).student(student)
                .fileUrl("https://uit.edu.vn/prior.pdf").build();
        when(assignmentRepository.findById(assignmentId)).thenReturn(Optional.of(sampleAssignment));
        when(submissionRepository.findByAssignmentIdAndStudentId(assignmentId, studentId)).thenReturn(Optional.of(prior));
        when(classMemberRepository.existsByCourseClassIdAndStudentId(classId, studentId)).thenReturn(true, false, false);
        when(assignmentRepository.findClassIdByAssignmentId(assignmentId)).thenReturn(Optional.of(classId));
        when(courseClassRepository.findForUpdateById(classId)).thenReturn(Optional.of(sampleClass));

        assertTrue(assignmentService.getAssignmentDetail(assignmentId, studentId, Role.ROLE_STUDENT).isSubmitted());
        assertEquals(ErrorCode.FORBIDDEN, assertThrows(AppException.class,
                () -> assignmentService.getAssignmentDetail(assignmentId, studentId, Role.ROLE_STUDENT)).getErrorCode());
        assertEquals(ErrorCode.FORBIDDEN, assertThrows(AppException.class,
                () -> assignmentService.submitAssignment(assignmentId, studentId, request)).getErrorCode());
        var permissionOrder = inOrder(courseClassRepository, classMemberRepository);
        permissionOrder.verify(courseClassRepository).findForUpdateById(classId);
        permissionOrder.verify(classMemberRepository).existsByCourseClassIdAndStudentId(classId, studentId);
        assertEquals("https://uit.edu.vn/prior.pdf", prior.getFileUrl());
        verify(submissionRepository, never()).save(any());
    }

    @Test
    @DisplayName("getAssignmentDetail & submitAssignment: Tạo bài nộp mới và cập nhật khi nộp lại")
    void assignmentDetailAndSubmit_NewAndResubmit_Success() {
        when(assignmentRepository.findClassIdByAssignmentId(assignmentId)).thenReturn(Optional.of(classId));
        when(courseClassRepository.findForUpdateById(classId)).thenReturn(Optional.of(sampleClass));
        when(classMemberRepository.existsByCourseClassIdAndStudentId(classId, studentId)).thenReturn(true);
        when(fileAccess.attachManagedFile(anyString(), eq(studentId), anySet(), nullable(String.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(assignmentRepository.findById(assignmentId)).thenReturn(Optional.of(sampleAssignment));
        when(submissionRepository.findByAssignmentIdAndStudentId(assignmentId, studentId)).thenReturn(Optional.empty());

        AssignmentDetailResponse initialDetail = assignmentService.getAssignmentDetail(assignmentId, studentId, Role.ROLE_STUDENT);
        assertFalse(initialDetail.isSubmitted());
        assertEquals("NT118.Q11", initialDetail.getClassCode());
        assertEquals("ThS. Trần Minh Khoa", initialDetail.getLecturerName());

        // 1. New submission
        when(userRepository.findById(studentId)).thenReturn(Optional.of(student));
        when(submissionRepository.save(any(Submission.class))).thenAnswer(inv -> inv.getArgument(0));

        SubmitAssignmentRequest firstReq = new SubmitAssignmentRequest("https://uit.edu.vn/submissions/report_v1.pdf", "report_v1.pdf");
        AssignmentDetailResponse submittedDetail = assignmentService.submitAssignment(assignmentId, studentId, firstReq);

        assertTrue(submittedDetail.isSubmitted());
        assertEquals("https://uit.edu.vn/submissions/report_v1.pdf", submittedDetail.getSubmittedFileUrl());
        assertNotNull(submittedDetail.getSubmittedAt());

        // 2. Resubmission update
        Submission existingSub = Submission.builder()
                .id(UUID.randomUUID())
                .assignment(sampleAssignment)
                .student(student)
                .fileUrl("https://uit.edu.vn/submissions/report_v1.pdf")
                .submittedAt(Instant.now().minus(1, ChronoUnit.HOURS))
                .build();
        when(submissionRepository.findByAssignmentIdAndStudentId(assignmentId, studentId))
                .thenReturn(Optional.of(existingSub));

        SubmitAssignmentRequest resubmitReq = new SubmitAssignmentRequest("https://uit.edu.vn/submissions/report_v2_final.zip", "report_v2_final.zip");
        AssignmentDetailResponse resubmittedDetail = assignmentService.submitAssignment(assignmentId, studentId, resubmitReq);

        assertTrue(resubmittedDetail.isSubmitted());
        assertEquals("https://uit.edu.vn/submissions/report_v2_final.zip", resubmittedDetail.getSubmittedFileUrl());
        verify(submissionRepository, times(2)).save(any(Submission.class));
    }

    @Test
    void freshGpsRecordsOnceAndTheSameDeviceCanReadTheResultAfterClose() {
        stubMember();
        when(attendanceRecordRepository.saveAndFlush(any(AttendanceRecord.class))).thenAnswer(invocation -> {
            AttendanceRecord record = invocation.getArgument(0);
            record.setId(UUID.randomUUID());
            return record;
        });
        var request = checkInRequest(new AttendanceLocationRequest(10.87, 106.8031, 50.0, false, 30_000L));

        AttendanceCheckInResponse result = attendanceService.checkIn(studentId, request);
        assertEquals("PRESENT", result.getStatus());
        assertEquals(AttendanceRecord.Source.DEVICE_REPORTED_GPS, result.getSource());
        assertEquals(0.0, result.getDistanceMeters());

        AttendanceRecord stored = AttendanceRecord.builder().id(result.getRecordId()).student(student)
                .deviceId("physical-device").latitude(10.87).longitude(106.8031).build();
        when(attendanceRecordRepository.findBySessionIdAndStudentId(sessionId, studentId))
                .thenReturn(Optional.of(stored));
        openSession.setStatus(SessionStatus.CLOSED);

        assertEquals(result.getRecordId(), attendanceService.checkIn(studentId, request).getRecordId());
        verify(attendanceRecordRepository, times(1)).saveAndFlush(any(AttendanceRecord.class));
    }

    @Test
    void firstGpsAfterManualPresentHasItsOwnTimeAndRetryPreservesIt() {
        stubMember();
        Instant manualTime = Instant.parse("2020-01-01T00:00:00Z");
        AttendanceRecord record = AttendanceRecord.builder().session(openSession).student(student)
                .scannedAt(manualTime).manuallyUpdatedAt(manualTime)
                .manuallyUpdatedBy(sampleClass.getLecturer().getId()).build();
        when(attendanceRecordRepository.findBySessionIdAndStudentId(sessionId, studentId))
                .thenReturn(Optional.of(record));
        when(attendanceRecordRepository.saveAndFlush(record)).thenReturn(record);
        var request = checkInRequest(new AttendanceLocationRequest(10.87, 106.8031, 10.0, false, 0L));

        assertEquals(AttendanceRecord.Source.LECTURER, record.getSource());
        var first = attendanceService.checkIn(studentId, request);
        assertEquals(AttendanceRecord.Source.DEVICE_REPORTED_GPS, first.getSource());
        assertTrue(Instant.parse(first.getScannedAt()).isAfter(manualTime));
        assertEquals(manualTime, record.getManuallyUpdatedAt());
        assertEquals(first.getScannedAt(), attendanceService.checkIn(studentId, request).getScannedAt());
    }

    @Test
    void outOfRangeAndInvalidLocationDoNotRecordAttendance() {
        stubMember();
        expectCheckInError(ErrorCode.GPS_OUT_OF_RANGE,
                new AttendanceLocationRequest(11.0, 106.8031, 5.0, false, 0L));
        expectCheckInError(ErrorCode.LOCATION_UNAVAILABLE,
                new AttendanceLocationRequest(10.87, 106.8031, 5.0, false, 30_001L));
        expectCheckInError(ErrorCode.LOCATION_INACCURATE,
                new AttendanceLocationRequest(10.87, 106.8031, 50.01, false, 0L));
        expectCheckInError(ErrorCode.LOCATION_MOCK,
                new AttendanceLocationRequest(10.87, 106.8031, 5.0, true, 0L));
        verify(attendanceRecordRepository, never()).saveAndFlush(any(AttendanceRecord.class));
    }

    @Test
    void deviceAlreadyUsedByAnotherStudentIsRejected() {
        stubMember();
        when(attendanceRecordRepository.findBySessionIdAndDeviceId(sessionId, "physical-device"))
                .thenReturn(Optional.of(AttendanceRecord.builder().student(otherStudent).build()));
        expectCheckInError(ErrorCode.DEVICE_ALREADY_USED, null);
    }

    @Test
    void nonMemberCannotCheckIn() {
        when(attendanceSessionRepository.findForUpdateById(sessionId)).thenReturn(Optional.of(openSession));
        expectCheckInError(ErrorCode.FORBIDDEN, null);
        verifyNoInteractions(attendanceRecordRepository);
    }

    @Test
    void expiredSessionCannotReceiveANewCheckInWhileDatabaseStatusIsOpen() {
        stubMember();
        openSession.setScheduledEndAt(Instant.now().minusSeconds(1));
        expectCheckInError(ErrorCode.SESSION_CLOSED, null);
        verify(attendanceRecordRepository, never()).saveAndFlush(any(AttendanceRecord.class));
    }

    private void stubMember() {
        when(attendanceSessionRepository.findForUpdateById(sessionId)).thenReturn(Optional.of(openSession));
        when(classMemberRepository.findByCourseClassIdAndStudentId(classId, studentId))
                .thenReturn(Optional.of(ClassMember.builder().student(student).build()));
    }

    private AttendanceCheckInRequest checkInRequest(AttendanceLocationRequest location) {
        return new AttendanceCheckInRequest(sessionId, "physical-device", location);
    }

    private void expectCheckInError(ErrorCode expected, AttendanceLocationRequest location) {
        assertEquals(expected, assertThrows(AppException.class,
                () -> attendanceService.checkIn(studentId, checkInRequest(location))).getErrorCode());
    }

    @Test
    @DisplayName("getClassGrades: Tính điểm trung bình chính xác và ánh xạ nhận xét của giảng viên")
    void getClassGrades_ComputesAverageAndMapsFeedback() {
        when(classMemberRepository.existsByCourseClassIdAndStudentId(classId, studentId)).thenReturn(true);
        Assignment a1 = Assignment.builder()
                .id(UUID.randomUUID())
                .courseClass(sampleClass)
                .title("Bài tập 1: Khởi tạo dự án")
                .deadline(Instant.now().minus(5, ChronoUnit.DAYS))
                .build();

        Assignment a2 = Assignment.builder()
                .id(UUID.randomUUID())
                .courseClass(sampleClass)
                .title("Bài tập 2: Thiết kế UI")
                .deadline(Instant.now().minus(1, ChronoUnit.DAYS))
                .build();

        Assignment a3 = Assignment.builder()
                .id(UUID.randomUUID())
                .courseClass(sampleClass)
                .title("Bài tập 3: Báo cáo giữa kỳ")
                .deadline(Instant.now().plus(5, ChronoUnit.DAYS))
                .build();

        Submission sub1 = Submission.builder()
                .id(UUID.randomUUID())
                .assignment(a1)
                .student(student)
                .fileUrl("https://uit.edu.vn/sub1.pdf")
                .score(8.5)
                .feedback("Bài làm tốt, cấu trúc rõ ràng.")
                .submittedAt(Instant.now().minus(6, ChronoUnit.DAYS))
                .build();

        Submission sub2 = Submission.builder()
                .id(UUID.randomUUID())
                .assignment(a2)
                .student(student)
                .fileUrl("https://uit.edu.vn/sub2.pdf")
                .score(9.0)
                .feedback("Giao diện chuẩn Material 3.")
                .submittedAt(Instant.now().minus(2, ChronoUnit.DAYS))
                .build();

        when(courseClassRepository.findById(classId)).thenReturn(Optional.of(sampleClass));
        when(assignmentRepository.findByCourseClassIdOrderByDeadlineAsc(classId)).thenReturn(List.of(a1, a2, a3));
        when(submissionRepository.findByAssignmentIdAndStudentId(a1.getId(), studentId)).thenReturn(Optional.of(sub1));
        when(submissionRepository.findByAssignmentIdAndStudentId(a2.getId(), studentId)).thenReturn(Optional.of(sub2));
        when(submissionRepository.findByAssignmentIdAndStudentId(a3.getId(), studentId)).thenReturn(Optional.empty());

        ClassGradesResponse gradesResponse = classService.getClassGrades(classId, studentId, Role.ROLE_STUDENT);

        assertEquals(classId, gradesResponse.getClassId());
        assertEquals("NT118.Q11", gradesResponse.getClassCode());
        assertEquals("ThS. Trần Minh Khoa", gradesResponse.getLecturerName());
        assertEquals(3, gradesResponse.getTotalAssignments());
        assertEquals(2, gradesResponse.getGradedCount());
        assertEquals(8.8, gradesResponse.getAverageScore(), 0.001);
        assertEquals(3, gradesResponse.getGrades().size());
        assertEquals("Bài làm tốt, cấu trúc rõ ràng.", gradesResponse.getGrades().get(0).getFeedback());
        assertEquals("K", gradesResponse.getGrades().get(0).getLecturerInitial());
        assertFalse(gradesResponse.getGrades().get(2).isSubmitted());
    }
}
