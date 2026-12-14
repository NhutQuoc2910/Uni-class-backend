package vn.edu.uit.edulens.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.*;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ChangePasswordRequest {

    @NotBlank(message = "Mật khẩu hiện tại không được để trống")
    private String currentPassword;

    @NotBlank(message = "Mật khẩu mới không được để trống")
    @Size(min = 6, message = "Mật khẩu mới phải chứa ít nhất 6 ký tự")
    private String newPassword;

    @NotBlank(message = "Mã OTP không được để trống")
    @Pattern(regexp = "[0-9]{6}", message = "Mã OTP phải gồm đúng 6 chữ số")
    private String otpCode;
}
