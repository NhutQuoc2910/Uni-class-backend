package vn.edu.uit.edulens.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.uit.edulens.dto.request.admin.CreateAdminUserRequest;
import vn.edu.uit.edulens.dto.request.admin.PatchAdminUserRequest;
import vn.edu.uit.edulens.dto.request.admin.UpdateAdminUserStatusRequest;
import vn.edu.uit.edulens.dto.response.ApiResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminPageResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminUserDetailResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminUserResponse;
import vn.edu.uit.edulens.entity.enums.AdminUserLifecycleStatus;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.entity.enums.UserStatus;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.security.CustomUserDetails;
import vn.edu.uit.edulens.service.AdminUserProvisioningService;
import vn.edu.uit.edulens.service.AdminUserService;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/users")
@RequiredArgsConstructor
public class AdminUserController {

    private final AdminUserService userService;
    private final AdminUserProvisioningService provisioning;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<AdminUserDetailResponse> create(
            @AuthenticationPrincipal CustomUserDetails admin, @Valid @RequestBody CreateAdminUserRequest request) {
        return ApiResponse.success("Đã tạo tài khoản", provisioning.create(actorId(admin), request));
    }

    private static UUID actorId(CustomUserDetails admin) {
        if (admin == null) throw new AppException(ErrorCode.UNAUTHORIZED);
        return admin.getId();
    }

    @GetMapping
    public ApiResponse<AdminPageResponse<AdminUserResponse>> listUsers(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Role role,
            @RequestParam(required = false) UserStatus status,
            @RequestParam(required = false) AdminUserLifecycleStatus lifecycleStatus,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ApiResponse.success(userService.listUsers(q, role, status, lifecycleStatus, page, size));
    }

    @GetMapping("/{id}")
    public ApiResponse<AdminUserDetailResponse> getUserDetail(@PathVariable UUID id) {
        return ApiResponse.success(userService.getUserDetail(id));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@AuthenticationPrincipal CustomUserDetails admin, @PathVariable UUID id) {
        UUID actor = actorId(admin);
        try {
            userService.delete(actor, id);
        } catch (AppException error) {
            if (error.getErrorCode() != ErrorCode.ADMIN_USER_DELETE_CONFLICT) throw error;
            userService.delete(actor, id);
        }
        return ApiResponse.success("Đã xóa tài khoản", null);
    }

    @PatchMapping("/{id}")
    public ApiResponse<AdminUserDetailResponse> updateProfile(
            @AuthenticationPrincipal CustomUserDetails admin, @PathVariable UUID id,
            @RequestBody PatchAdminUserRequest request) {
        return ApiResponse.success(userService.updateProfile(actorId(admin), id, request));
    }

    @PutMapping("/{id}/archive")
    public ApiResponse<AdminUserResponse> archive(@AuthenticationPrincipal CustomUserDetails admin, @PathVariable UUID id) {
        return ApiResponse.success(userService.setArchived(actorId(admin), id, true));
    }

    @PutMapping("/{id}/restore")
    public ApiResponse<AdminUserResponse> restore(@AuthenticationPrincipal CustomUserDetails admin, @PathVariable UUID id) {
        return ApiResponse.success(userService.setArchived(actorId(admin), id, false));
    }

    @PutMapping("/{id}/status")
    public ApiResponse<AdminUserResponse> updateStatus(
            @AuthenticationPrincipal CustomUserDetails admin, @PathVariable UUID id, @Valid @RequestBody UpdateAdminUserStatusRequest request
    ) {
        return ApiResponse.success(userService.updateStatus(actorId(admin), id, request.status()));
    }
}
