package vn.edu.uit.edulens.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import vn.edu.uit.edulens.dto.request.*;
import vn.edu.uit.edulens.dto.response.ApiResponse;
import vn.edu.uit.edulens.dto.response.AuthResponse;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.service.AuthService;

import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import vn.edu.uit.edulens.dto.response.AcademicUnitResponse;
import vn.edu.uit.edulens.entity.enums.Role;

@Tag(name = "1. Authentication", description = "Các API xác thực và tài khoản (Public)")
@SecurityRequirements
@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    @GetMapping("/academic-units")
    public ApiResponse<List<AcademicUnitResponse>> academicUnits(@RequestParam Role role) {
        return ApiResponse.success(authService.academicUnits(role));
    }

    @ExceptionHandler({MissingServletRequestParameterException.class, MethodArgumentTypeMismatchException.class})
    public ResponseEntity<ApiResponse<Void>> handleInvalidQueryParameter() {
        ErrorCode error = ErrorCode.INVALID_INPUT;
        return ResponseEntity.badRequest().body(ApiResponse.error(error.getCode(), error.getMessage()));
    }

    @Operation(summary = "Gửi OTP xác thực đăng ký")
    @SecurityRequirements
    @PostMapping("/send-otp")
    public ResponseEntity<ApiResponse<String>> sendOtp(
            @Valid @RequestBody SendOtpRequest request) {

        String message = authService.sendOtp(request);

        return ResponseEntity.ok(ApiResponse.success(message, message));
    }
    
    @Operation(summary = "Đăng nhập bằng Email hoặc SĐT")
    @SecurityRequirements
    @PostMapping("/login")
    public ResponseEntity<ApiResponse<AuthResponse>> login(@Valid @RequestBody LoginRequest request) {
        AuthResponse authResponse = authService.login(request);
        return ResponseEntity.ok(ApiResponse.success("Đăng nhập thành công", authResponse));
    }

    @Operation(summary = "Yêu cầu mã OTP quên mật khẩu qua Email")
    @SecurityRequirements
    @PostMapping("/forgot-password")
    public ResponseEntity<ApiResponse<String>> forgotPassword(@Valid @RequestBody ForgotPasswordRequest request) {
        String message = authService.forgotPassword(request);
        return ResponseEntity.ok(ApiResponse.success(message, message));
    }

    @Operation(summary = "Xác thực mã OTP 6 số")
    @SecurityRequirements
    @PostMapping("/verify-otp")
    public ResponseEntity<ApiResponse<Map<String, Object>>> verifyOtp(@Valid @RequestBody VerifyOtpRequest request) {
        boolean verified = authService.verifyOtp(request);
        return ResponseEntity.ok(ApiResponse.success(
                "Xác thực OTP thành công",
                Map.of("verified", verified, "message", "Xác thực OTP thành công")
        ));
    }

    @Operation(summary = "Đặt lại mật khẩu mới sau khi xác thực OTP thành công")
    @SecurityRequirements
    @PostMapping("/reset-password")
    public ResponseEntity<ApiResponse<String>> resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
        String message = authService.resetPassword(request);
        return ResponseEntity.ok(ApiResponse.success(message, message));
    }
}
