package vn.edu.uit.edulens.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.uit.edulens.dto.response.ApiResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminAttendanceSessionDetailResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminAttendanceSessionItem;
import vn.edu.uit.edulens.dto.response.admin.AdminAttendanceSummaryResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminSemesterPageResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminStudentAbsenceAlertItem;
import vn.edu.uit.edulens.dto.response.admin.LowAttendanceClassSummary;
import vn.edu.uit.edulens.entity.enums.SessionStatus;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.service.AdminAttendanceService;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/attendance")
@RequiredArgsConstructor
public class AdminAttendanceSessionController {

    private final AdminAttendanceService attendanceService;

    @GetMapping("/summary")
    public ApiResponse<AdminAttendanceSummaryResponse> summary(
            @RequestParam(required = false) String semester,
            @RequestParam(required = false) UUID semesterId
    ) {
        return ApiResponse.success(attendanceService.getSummary(semester, semesterId));
    }

    @GetMapping("/sessions")
    public ApiResponse<AdminSemesterPageResponse<AdminAttendanceSessionItem>> sessions(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String semester,
            @RequestParam(required = false) UUID semesterId,
            @RequestParam(required = false) UUID classId,
            @RequestParam(required = false) SessionStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ApiResponse.success(attendanceService.listSessions(q, semester, semesterId, classId, status, page, size));
    }

    @GetMapping("/sessions/{id}")
    public ApiResponse<AdminAttendanceSessionDetailResponse> sessionDetail(@PathVariable UUID id) {
        return ApiResponse.success(attendanceService.getSessionDetail(id));
    }

    @PutMapping("/sessions/{id}/close")
    public ApiResponse<Void> rejectLegacyClose() {
        throw new AppException(ErrorCode.FORBIDDEN);
    }

    @GetMapping("/alerts/classes")
    public ApiResponse<AdminSemesterPageResponse<LowAttendanceClassSummary>> classAlerts(
            @RequestParam(required = false) String semester,
            @RequestParam(required = false) UUID semesterId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ApiResponse.success(attendanceService.listLowAttendanceClasses(semester, semesterId, page, size));
    }

    @GetMapping("/alerts/students")
    public ApiResponse<AdminSemesterPageResponse<AdminStudentAbsenceAlertItem>> studentAlerts(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String semester,
            @RequestParam(required = false) UUID semesterId,
            @RequestParam(required = false) UUID classId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ApiResponse.success(attendanceService.listHighAbsenceStudents(q, semester, semesterId, classId, page, size));
    }
}
