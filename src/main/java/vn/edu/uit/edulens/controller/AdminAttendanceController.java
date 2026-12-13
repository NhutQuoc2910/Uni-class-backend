package vn.edu.uit.edulens.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.uit.edulens.dto.response.ApiResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminAttendanceResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminSemesterPageResponse;
import vn.edu.uit.edulens.service.AdminClassQueryService;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/attendance-by-class")
@RequiredArgsConstructor
public class AdminAttendanceController {

    private final AdminClassQueryService classQueryService;

    @GetMapping
    public ApiResponse<AdminSemesterPageResponse<AdminAttendanceResponse>> list(
            @RequestParam(required = false) String semester,
            @RequestParam(required = false) UUID semesterId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ApiResponse.success(classQueryService.listAttendance(semester, semesterId, page, size));
    }
}
