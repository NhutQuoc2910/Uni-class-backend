package vn.edu.uit.edulens.dto.request.admin;

import jakarta.validation.constraints.NotNull;
import vn.edu.uit.edulens.entity.enums.UserStatus;

public record UpdateAdminUserStatusRequest(
        @NotNull(message = "Vui lòng chọn trạng thái tài khoản") UserStatus status
) {
}
