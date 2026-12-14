package vn.edu.uit.edulens.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import vn.edu.uit.edulens.dto.request.admin.AdminAcademicUnitCreateRequest;
import vn.edu.uit.edulens.dto.request.admin.AdminAcademicUnitPatchRequest;
import vn.edu.uit.edulens.dto.response.ApiResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminAcademicUnitResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminAcademicUnitResponse.LifecycleStatus;
import vn.edu.uit.edulens.dto.response.admin.AdminPageResponse;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.security.CustomUserDetails;
import vn.edu.uit.edulens.service.AdminAcademicUnitService;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/academic-units")
@RequiredArgsConstructor
public class AdminAcademicUnitController {
    private final AdminAcademicUnitService units;

    @GetMapping
    public ApiResponse<AdminPageResponse<AdminAcademicUnitResponse>> list(
            @RequestParam(required = false) Role role,
            @RequestParam(required = false) LifecycleStatus lifecycleStatus,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(units.list(role, lifecycleStatus, page, size));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<AdminAcademicUnitResponse> create(@AuthenticationPrincipal CustomUserDetails admin,
                                                        @Valid @RequestBody AdminAcademicUnitCreateRequest request) {
        return ApiResponse.success("Đã tạo mục danh mục học vụ", units.create(actorId(admin), request));
    }

    @PatchMapping("/{key}")
    public ApiResponse<AdminAcademicUnitResponse> update(@AuthenticationPrincipal CustomUserDetails admin,
                                                        @PathVariable String key,
                                                        @RequestBody AdminAcademicUnitPatchRequest request) {
        return ApiResponse.success("Đã cập nhật danh mục học vụ", units.update(actorId(admin), key, request));
    }

    @PutMapping("/{key}/archive")
    public ApiResponse<AdminAcademicUnitResponse> archive(@AuthenticationPrincipal CustomUserDetails admin,
                                                         @PathVariable String key) {
        return ApiResponse.success("Đã ngừng sử dụng mục danh mục", units.setArchived(actorId(admin), key, true));
    }

    @PutMapping("/{key}/restore")
    public ApiResponse<AdminAcademicUnitResponse> restore(@AuthenticationPrincipal CustomUserDetails admin,
                                                         @PathVariable String key) {
        return ApiResponse.success("Đã khôi phục mục danh mục", units.setArchived(actorId(admin), key, false));
    }

    private static UUID actorId(CustomUserDetails admin) {
        if (admin == null) {
            throw new AppException(ErrorCode.UNAUTHORIZED);
        }
        return admin.getId();
    }
}
