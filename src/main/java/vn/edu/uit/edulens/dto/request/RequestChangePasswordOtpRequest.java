package vn.edu.uit.edulens.dto.request;

import jakarta.validation.constraints.NotBlank;

public record RequestChangePasswordOtpRequest(
        @NotBlank(message = "Mật khẩu hiện tại không được để trống") String currentPassword
) {
    @Override
    public String toString() {
        return "RequestChangePasswordOtpRequest[redacted]";
    }
}
