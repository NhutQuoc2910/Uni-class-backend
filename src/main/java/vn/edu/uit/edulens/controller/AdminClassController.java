package vn.edu.uit.edulens.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.uit.edulens.dto.response.ApiResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminClassDetailResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminClassResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminSemesterPageResponse;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.service.AdminClassArchiveService;
import vn.edu.uit.edulens.service.AdminClassQueryService;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/classes")
@RequiredArgsConstructor
public class AdminClassController {

    private final AdminClassQueryService classQueryService;
    private final AdminClassArchiveService classArchiveService;

    @GetMapping
    public ApiResponse<AdminSemesterPageResponse<AdminClassResponse>> list(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String semester,
            @RequestParam(required = false) ClassStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ApiResponse.success(classQueryService.listClasses(q, semester, status, page, size));
    }

    @PutMapping("/{id}/archive")
    public ApiResponse<AdminClassResponse> archive(@PathVariable UUID id) {
        return ApiResponse.success("Đã lưu trữ lớp học", classArchiveService.archive(id));
    }

    @PutMapping("/{id}/restore")
    public ApiResponse<AdminClassResponse> restore(@PathVariable UUID id) {
        return ApiResponse.success("Đã khôi phục lớp học", classArchiveService.restore(id));
    }

    @GetMapping("/{id}")
    public ApiResponse<AdminClassDetailResponse> detail(@PathVariable UUID id) {
        return ApiResponse.success(classQueryService.getClassDetail(id));
    }
}
