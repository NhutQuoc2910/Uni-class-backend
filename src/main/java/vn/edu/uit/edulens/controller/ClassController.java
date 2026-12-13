package vn.edu.uit.edulens.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import vn.edu.uit.edulens.dto.request.*;
import vn.edu.uit.edulens.dto.response.*;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.security.CustomUserDetails;
import vn.edu.uit.edulens.service.AssignmentService;
import vn.edu.uit.edulens.service.AttendanceService;
import vn.edu.uit.edulens.service.ClassEnrollmentService;
import vn.edu.uit.edulens.service.ClassService;
import vn.edu.uit.edulens.service.ClassWriteRequestService;
import vn.edu.uit.edulens.service.ClassWriteRequestService.Outcome;
import vn.edu.uit.edulens.service.LecturerClassMemberService;
import vn.edu.uit.edulens.service.ScheduleService;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static vn.edu.uit.edulens.service.ClassWriteRequestService.REQUEST_HEADER;

@Tag(name = "4. Classes", description = "Danh sách lớp, ghi danh, thành viên, tài liệu, thống kê và bảng điểm")
@RestController
@RequestMapping("/api/v1/classes")
@RequiredArgsConstructor
public class ClassController {

    private final ScheduleService scheduleService;
    private final ClassService classService;
    private final ClassEnrollmentService enrollment;
    private final LecturerClassMemberService lecturerMembers;
    private final AssignmentService assignmentService;
    private final AttendanceService attendanceService;
    private final ClassWriteRequestService classWrites;

    @Operation(summary = "Lấy danh sách lớp học của người dùng hiện tại")
    @GetMapping
    public ResponseEntity<ApiResponse<List<CourseClassItem>>> getClasses(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @RequestParam(required = false) UUID semesterId
    ) {
        if (userDetails == null) {
            return ResponseEntity.ok(ApiResponse.success(Collections.emptyList()));
        }
        List<CourseClassItem> classes = classService.getClasses(
                userDetails.getId(),
                userDetails.getUser().getRole(),
                semesterId
        );
        return ResponseEntity.ok(ApiResponse.success(classes));
    }

    @PostMapping
    public void createClass() {
        throw new AppException(ErrorCode.FORBIDDEN);
    }

    @PutMapping("/{classId}/archive")
    public void archiveClass() {
        throw new AppException(ErrorCode.FORBIDDEN);
    }

    @DeleteMapping("/{classId}")
    public void deleteClass() {
        throw new AppException(ErrorCode.FORBIDDEN);
    }

    @PostMapping("/join")
    public void joinClass() {
        throw new AppException(ErrorCode.INVITE_CODE_JOIN_GONE);
    }

    @Operation(summary = "Tìm lớp đang mở đăng ký")
    @GetMapping("/open")
    @PreAuthorize("hasRole('STUDENT')")
    public ApiResponse<List<OpenCourseClassItem>> listOpen(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) UUID semesterId
    ) {
        return ApiResponse.success(enrollment.listOpen(userDetails.getId(), q, semesterId));
    }

    @Operation(summary = "Đăng ký vào lớp đang mở")
    @PostMapping("/{classId}/enroll")
    @PreAuthorize("hasRole('STUDENT')")
    public ApiResponse<CourseClassItem> enroll(@AuthenticationPrincipal CustomUserDetails userDetails, @PathVariable UUID classId) {
        return ApiResponse.success("Đã đăng ký lớp học", enrollment.enroll(userDetails.getId(), classId));
    }

    @Operation(summary = "Rời lớp đang mở đăng ký")
    @DeleteMapping("/{classId}/leave")
    @PreAuthorize("hasRole('STUDENT')")
    public ApiResponse<Void> leave(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable UUID classId,
            @RequestHeader(name = REQUEST_HEADER, required = false) UUID requestId
    ) {
        if (requestId == null) {
            enrollment.leave(userDetails.getId(), classId);
        } else {
            classWrites.apply(userDetails.getId(), requestId, () -> {
                enrollment.leave(userDetails.getId(), classId);
                return null;
            });
        }
        return ApiResponse.success("Đã rời lớp học", null);
    }

    @Operation(summary = "Hủy yêu cầu rời lớp chưa hoàn tất hoặc xác nhận yêu cầu đã thành công")
    @PutMapping("/leave-requests/{id}/cancel")
    @PreAuthorize("hasRole('STUDENT')")
    public ApiResponse<Outcome> cancelLeave(
            @AuthenticationPrincipal CustomUserDetails userDetails, @PathVariable UUID id
    ) {
        return ApiResponse.success(classWrites.cancelOrRead(userDetails.getId(), id));
    }

    @Operation(summary = "Lấy chi tiết lớp học (Thông báo, Tài liệu, Bài tập, Điểm danh)")
    @GetMapping("/{classId}")
    public ResponseEntity<ApiResponse<ClassDetailResponse>> getClassDetail(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable UUID classId
    ) {
        ClassDetailResponse detail = classService.getClassDetail(
                classId,
                userDetails.getId(),
                userDetails.getUser().getRole()
        );
        return ResponseEntity.ok(ApiResponse.success(detail));
    }

    @PreAuthorize("hasAuthority('ROLE_LECTURER')")
    @Operation(summary = "Lấy danh sách sinh viên trong lớp kèm thống kê chuyên cần và bài tập")
    @GetMapping("/{classId}/members")
    public ResponseEntity<ApiResponse<List<ClassMemberItemResponse>>> getClassMembers(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable UUID classId
    ) {
        List<ClassMemberItemResponse> members = classService.getClassMembers(classId, userDetails.getId());
        return ResponseEntity.ok(ApiResponse.success(members));
    }

    @PreAuthorize("hasRole('LECTURER')")
    @Operation(summary = "Giảng viên phụ trách thêm sinh viên vào lớp bằng MSSV")
    @PostMapping("/{classId}/members")
    public ApiResponse<Void> addClassStudent(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable UUID classId,
            @Valid @RequestBody AddClassStudentRequest request
    ) {
        lecturerMembers.addStudent(classId, userDetails.getId(), request.studentCode());
        return ApiResponse.success("Đã thêm sinh viên vào lớp", null);
    }

    @DeleteMapping("/{classId}/members/{studentId}")
    public void removeClassMember() {
        throw new AppException(ErrorCode.FORBIDDEN);
    }

    @PreAuthorize("hasAuthority('ROLE_LECTURER')")
    @Operation(summary = "Giảng viên đăng tải tài liệu hoặc thông báo mới cho lớp học")
    @PostMapping("/{classId}/materials")
    public ResponseEntity<ApiResponse<ClassDetailResponse.MaterialItem>> createMaterial(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable UUID classId,
            @Valid @RequestBody CreateMaterialRequest request
    ) {
        ClassDetailResponse.MaterialItem created = classService.createMaterial(classId, userDetails.getId(), request);
        return ResponseEntity.ok(ApiResponse.success("Đăng tải tài liệu thành công", created));
    }

    @PreAuthorize("hasAuthority('ROLE_LECTURER')")
    @Operation(summary = "Giảng viên xóa tài liệu hoặc thông báo của lớp học")
    @DeleteMapping("/{classId}/materials/{materialId}")
    public ResponseEntity<ApiResponse<Void>> deleteMaterial(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable UUID classId,
            @PathVariable UUID materialId
    ) {
        UUID lecturerId = userDetails != null ? userDetails.getId() : null;
        classService.deleteMaterial(classId, materialId, lecturerId);
        return ResponseEntity.ok(ApiResponse.success("Xóa tài liệu thành công", null));
    }

    @PreAuthorize("hasAuthority('ROLE_LECTURER')")
    @Operation(summary = "Giảng viên tạo bài tập mới cho lớp học")
    @PostMapping("/{classId}/assignments")
    public ResponseEntity<ApiResponse<ClassDetailResponse.ClassAssignmentItem>> createAssignment(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable UUID classId,
            @Valid @RequestBody CreateAssignmentRequest request
    ) {
        ClassDetailResponse.ClassAssignmentItem created = assignmentService.createAssignment(classId, userDetails.getId(), request);
        return ResponseEntity.ok(ApiResponse.success("Tạo bài tập mới thành công", created));
    }

    @PreAuthorize("hasAuthority('ROLE_LECTURER')")
    @Operation(summary = "Giảng viên xóa bài tập của lớp học")
    @DeleteMapping("/{classId}/assignments/{assignmentId}")
    public ResponseEntity<ApiResponse<Void>> deleteAssignment(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable UUID classId,
            @PathVariable UUID assignmentId
    ) {
        UUID lecturerId = userDetails != null ? userDetails.getId() : null;
        assignmentService.deleteAssignment(classId, assignmentId, lecturerId);
        return ResponseEntity.ok(ApiResponse.success("Xóa bài tập thành công", null));
    }

    @PreAuthorize("hasAuthority('ROLE_LECTURER')")
    @Operation(summary = "Giảng viên mở phiên điểm danh cho lớp học")
    @PostMapping("/{classId}/attendance-sessions")
    public ResponseEntity<ApiResponse<LiveAttendanceSessionResponse>> openAttendanceSession(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable UUID classId,
            @Valid @RequestBody OpenAttendanceSessionRequest request
    ) {
        UUID lecturerId = userDetails != null ? userDetails.getId() : null;
        LiveAttendanceSessionResponse session = attendanceService.openSession(classId, request, lecturerId);
        return ResponseEntity.ok(ApiResponse.success("Mở phiên điểm danh thành công", session));
    }

    @PreAuthorize("hasAuthority('ROLE_LECTURER')")
    @Operation(summary = "Lấy thống kê cuối kỳ của lớp học (chuyên cần, cảnh báo vắng >20%, phổ điểm 6 cột)")
    @GetMapping("/{classId}/statistics")
    public ResponseEntity<ApiResponse<ClassStatisticsResponse>> getClassStatistics(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable UUID classId
    ) {
        ClassStatisticsResponse stats = classService.getClassStatistics(classId, userDetails.getId());
        return ResponseEntity.ok(ApiResponse.success(stats));
    }

    @Operation(summary = "Lấy bảng điểm trung bình và nhận xét giảng viên của lớp học")
    @GetMapping("/{classId}/grades")
    public ResponseEntity<ApiResponse<ClassGradesResponse>> getClassGrades(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable UUID classId
    ) {
        ClassGradesResponse grades = classService.getClassGrades(
                classId, userDetails.getId(), userDetails.getUser().getRole());
        return ResponseEntity.ok(ApiResponse.success(grades));
    }
    // ==================== CLASS SCHEDULE ====================

@PreAuthorize("hasAuthority('ROLE_LECTURER')")
@Operation(summary = "Giảng viên tạo lịch học định kỳ cho lớp")
@PostMapping("/{classId}/schedules")
public ResponseEntity<ApiResponse<ClassScheduleResponse>> createSchedule(
        @AuthenticationPrincipal CustomUserDetails userDetails,
        @PathVariable UUID classId,
        @Valid @RequestBody CreateClassScheduleRequest request
) {
    ClassScheduleResponse result = scheduleService.createSchedule(
            classId,
            userDetails.getId(),
            request
    );

    return ResponseEntity.ok(
            ApiResponse.success("Tạo lịch học thành công", result)
    );
}

    @Operation(summary = "Xem lịch học định kỳ của lớp")
    @GetMapping("/{classId}/schedules")
    public ResponseEntity<ApiResponse<List<ClassScheduleResponse>>> getClassSchedules(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable UUID classId
    ) {
        if (userDetails == null) {
            return ResponseEntity.ok(ApiResponse.success(Collections.emptyList()));
        }
        List<ClassScheduleResponse> result = scheduleService.getClassSchedules(
                classId,
                userDetails.getId()
        );

        return ResponseEntity.ok(ApiResponse.success(result));
    }

    @Operation(summary = "Lấy danh sách ngoại lệ lịch học của lớp")
    @GetMapping("/{classId}/schedule-exceptions")
    public ResponseEntity<ApiResponse<List<ScheduleExceptionResponse>>> getClassScheduleExceptions(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable UUID classId
    ) {
        if (userDetails == null) {
            return ResponseEntity.ok(ApiResponse.success(Collections.emptyList()));
        }
        List<ScheduleExceptionResponse> exceptions = scheduleService.getClassExceptions(
                classId,
                userDetails.getId(),
                userDetails.getUser().getRole()
        );
        return ResponseEntity.ok(ApiResponse.success(exceptions));
    }

@PreAuthorize("hasAuthority('ROLE_LECTURER')")
@Operation(summary = "Giảng viên cập nhật lịch học định kỳ")
@PutMapping("/{classId}/schedules/{scheduleId}")
public ResponseEntity<ApiResponse<ClassScheduleResponse>> updateSchedule(
        @AuthenticationPrincipal CustomUserDetails userDetails,
        @PathVariable UUID classId,
        @PathVariable UUID scheduleId,
        @Valid @RequestBody CreateClassScheduleRequest request
) {
    ClassScheduleResponse result = scheduleService.updateSchedule(
            classId,
            scheduleId,
            userDetails.getId(),
            request
    );

    return ResponseEntity.ok(
            ApiResponse.success("Cập nhật lịch học thành công", result)
    );
}

    @PreAuthorize("hasAuthority('ROLE_LECTURER')")
    @Operation(summary = "Giảng viên xóa lịch học định kỳ của lớp")
    @DeleteMapping("/{classId}/schedules/{scheduleId}")
    public ResponseEntity<ApiResponse<Void>> deleteSchedule(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable UUID classId,
            @PathVariable UUID scheduleId
    ) {
        UUID lecturerId = userDetails != null ? userDetails.getId() : null;
        scheduleService.deleteSchedule(classId, scheduleId, lecturerId);
        return ResponseEntity.ok(ApiResponse.success("Xóa lịch học thành công", null));
    }

// ==================== SCHEDULE EXCEPTIONS ====================

@PreAuthorize("hasAuthority('ROLE_LECTURER')")
@Operation(summary = "Giảng viên tạo ngoại lệ lịch học: hủy, đổi lịch hoặc học bù")
@PostMapping("/{classId}/schedule-exceptions")
public ResponseEntity<ApiResponse<ScheduleExceptionResponse>> createScheduleException(
        @AuthenticationPrincipal CustomUserDetails userDetails,
        @PathVariable UUID classId,
        @Valid @RequestBody CreateScheduleExceptionRequest request
) {
    ScheduleExceptionResponse result = scheduleService.createException(
            classId,
            userDetails.getId(),
            request
    );

    return ResponseEntity.ok(
            ApiResponse.success("Tạo thay đổi lịch học thành công", result)
    );
}

    @PreAuthorize("hasAuthority('ROLE_LECTURER')")
    @Operation(summary = "Giảng viên công bố thay đổi lịch học")
    @PatchMapping("/{classId}/schedule-exceptions/{exceptionId}/publish")
    public ResponseEntity<ApiResponse<ScheduleExceptionResponse>> publishScheduleException(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable UUID classId,
            @PathVariable UUID exceptionId
    ) {
        ScheduleExceptionResponse result = scheduleService.publishException(
                classId,
                exceptionId,
                userDetails.getId()
        );

        return ResponseEntity.ok(
                ApiResponse.success("Công bố thay đổi lịch học thành công", result)
        );
    }

    @PreAuthorize("hasAuthority('ROLE_LECTURER')")
    @Operation(summary = "Giảng viên thu hồi thay đổi lịch học đã công bố")
    @PatchMapping("/{classId}/schedule-exceptions/{exceptionId}/revoke")
    public ResponseEntity<ApiResponse<ScheduleExceptionResponse>> revokeScheduleException(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable UUID classId,
            @PathVariable UUID exceptionId
    ) {
        ScheduleExceptionResponse result = scheduleService.revokeException(
                classId,
                exceptionId,
                userDetails.getId()
        );

        return ResponseEntity.ok(
                ApiResponse.success("Thu hồi thay đổi lịch học thành công", result)
        );
    }
}
