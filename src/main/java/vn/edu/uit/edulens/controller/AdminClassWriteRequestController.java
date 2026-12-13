package vn.edu.uit.edulens.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.uit.edulens.dto.response.ApiResponse;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.security.CustomUserDetails;
import vn.edu.uit.edulens.service.AdminClassWriteRequestService;
import vn.edu.uit.edulens.service.AdminClassWriteRequestService.Outcome;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/class-write-requests")
@RequiredArgsConstructor
public class AdminClassWriteRequestController {
    private final AdminClassWriteRequestService requests;

    @PutMapping("/{id}/cancel")
    public ApiResponse<Outcome> cancel(@PathVariable UUID id, @AuthenticationPrincipal CustomUserDetails admin) {
        if (admin == null) throw new AppException(ErrorCode.UNAUTHORIZED);
        return ApiResponse.success(requests.cancelOrRead(admin.getId(), id));
    }
}
