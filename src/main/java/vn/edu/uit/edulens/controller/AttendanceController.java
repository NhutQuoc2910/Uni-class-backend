package vn.edu.uit.edulens.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import vn.edu.uit.edulens.dto.request.AttendanceCheckInRequest;
import vn.edu.uit.edulens.dto.request.UpdateAttendanceRequest;
import vn.edu.uit.edulens.dto.response.ApiResponse;
import vn.edu.uit.edulens.dto.response.AttendanceCheckInResponse;
import vn.edu.uit.edulens.dto.response.LiveAttendanceSessionResponse;
import vn.edu.uit.edulens.security.CustomUserDetails;
import vn.edu.uit.edulens.service.AttendanceService;

import java.util.UUID;

@Tag(name = "7. Attendance", description = "Điểm danh bằng vị trí và theo dõi phiên trực tiếp")
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class AttendanceController {

    private final AttendanceService attendanceService;

    @PreAuthorize("hasAuthority('ROLE_STUDENT')")
    @Operation(summary = "Sinh viên điểm danh bằng vị trí")
    @PostMapping("/attendance/check-in")
    public ResponseEntity<ApiResponse<AttendanceCheckInResponse>> checkIn(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @Valid @RequestBody AttendanceCheckInRequest request
    ) {
        AttendanceCheckInResponse response = attendanceService.checkIn(userDetails.getId(), request);
        return ResponseEntity.ok(ApiResponse.success("Điểm danh thành công", response));
    }

    @PreAuthorize("hasAuthority('ROLE_LECTURER')")
    @Operation(summary = "Giảng viên theo dõi trực tiếp danh sách sinh viên trong phiên")
    @GetMapping({"/attendance-sessions/{sessionId}/live", "/attendance/sessions/{sessionId}/live"})
    public ResponseEntity<ApiResponse<LiveAttendanceSessionResponse>> getLiveSession(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable UUID sessionId
    ) {
        UUID lecturerId = userDetails != null ? userDetails.getId() : null;
        LiveAttendanceSessionResponse live = attendanceService.getLiveSession(sessionId, lecturerId);
        return ResponseEntity.ok(ApiResponse.success(live));
    }

    @PreAuthorize("hasAuthority('ROLE_LECTURER')")
    @PutMapping("/attendance-sessions/{sessionId}/students/{studentId}")
    public ResponseEntity<ApiResponse<LiveAttendanceSessionResponse>> updateStudent(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable UUID sessionId,
            @PathVariable UUID studentId,
            @Valid @RequestBody UpdateAttendanceRequest request
    ) {
        return ResponseEntity.ok(ApiResponse.success(
                attendanceService.updateStudent(sessionId, studentId, request.status(), userDetails.getId())));
    }

    @PreAuthorize("hasAuthority('ROLE_LECTURER')")
    @Operation(summary = "Giảng viên chốt và đóng phiên điểm danh")
    @PutMapping({"/attendance-sessions/{sessionId}/close", "/attendance/sessions/{sessionId}/close"})
    public ResponseEntity<ApiResponse<LiveAttendanceSessionResponse>> closeSession(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @PathVariable UUID sessionId
    ) {
        UUID lecturerId = userDetails != null ? userDetails.getId() : null;
        LiveAttendanceSessionResponse closed = attendanceService.closeSession(sessionId, lecturerId);
        return ResponseEntity.ok(ApiResponse.success("Đã chốt phiên điểm danh", closed));
    }
}
