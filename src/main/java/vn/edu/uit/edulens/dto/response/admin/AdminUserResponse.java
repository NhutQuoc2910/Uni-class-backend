package vn.edu.uit.edulens.dto.response.admin;

import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.AdminUserLifecycleStatus;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.entity.enums.UserStatus;

import java.util.UUID;

public record AdminUserResponse(
        UUID id, String fullName, String email, String studentId, String lecturerId, Role role,
        UserStatus status, AdminUserLifecycleStatus lifecycleStatus
) {
    public static AdminUserResponse from(User user) {
        return new AdminUserResponse(
                user.getId(), user.getFullName(), user.getEmail(),
                user.getStudentId(), user.getLecturerId(), user.getRole(), user.getStatus(), AdminUserLifecycleStatus.from(user));
    }
}
