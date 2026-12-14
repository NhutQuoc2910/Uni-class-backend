package vn.edu.uit.edulens.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import vn.edu.uit.edulens.dto.request.admin.AdminSemesterRequest;
import vn.edu.uit.edulens.dto.response.ApiResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminSemesterArchiveResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminSemesterResponse;
import vn.edu.uit.edulens.entity.enums.SemesterStatus;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.security.CustomUserDetails;
import vn.edu.uit.edulens.service.SemesterArchiveService;
import vn.edu.uit.edulens.service.SemesterService;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/semesters")
@RequiredArgsConstructor
public class AdminSemesterController {
    private final SemesterService semesters;
    private final SemesterArchiveService archive;

    @GetMapping
    public ApiResponse<List<AdminSemesterResponse>> list(
            @RequestParam(required = false) SemesterStatus status,
            @RequestParam(defaultValue = "false") boolean selectableOnly) {
        return ApiResponse.success(semesters.listAdmin(status, selectableOnly));
    }

    @PostMapping
    public ApiResponse<AdminSemesterResponse> create(@AuthenticationPrincipal CustomUserDetails admin,
                                                     @Valid @RequestBody AdminSemesterRequest request) {
        return ApiResponse.success("Đã tạo học kỳ", semesters.create(actorId(admin), request));
    }

    @PutMapping("/{id}")
    public ApiResponse<AdminSemesterResponse> update(@AuthenticationPrincipal CustomUserDetails admin,
                                                     @PathVariable UUID id,
                                                     @Valid @RequestBody AdminSemesterRequest request) {
        return ApiResponse.success("Đã cập nhật học kỳ", semesters.update(actorId(admin), id, request));
    }

    @PostMapping("/{id}/archive")
    public ApiResponse<AdminSemesterArchiveResponse> archive(@AuthenticationPrincipal CustomUserDetails admin,
                                                             @PathVariable UUID id) {
        return ApiResponse.success("Đã lưu trữ học kỳ", archive.archiveNow(actorId(admin), id));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@AuthenticationPrincipal CustomUserDetails admin, @PathVariable UUID id) {
        semesters.delete(actorId(admin), id);
        return ApiResponse.success("Đã xóa học kỳ", null);
    }

    private static UUID actorId(CustomUserDetails admin) {
        if (admin == null) throw new AppException(ErrorCode.UNAUTHORIZED);
        return admin.getId();
    }

}
