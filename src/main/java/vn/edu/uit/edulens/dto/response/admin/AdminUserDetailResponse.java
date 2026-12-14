package vn.edu.uit.edulens.dto.response.admin;

import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.AdminUserLifecycleStatus;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.entity.enums.UserStatus;

import java.time.Instant;
import java.util.UUID;

public record AdminUserDetailResponse(
        UUID id,
        String fullName,
        String email,
        String phone,
        Role role,
        UserStatus status,
        AdminUserLifecycleStatus lifecycleStatus,
        String studentId,
        String lecturerId,
        String faculty,
        String cohort,
        String educationProgram,
        String academicDegree,
        String academicRank,
        String position,
        Instant createdAt,
        long enrolledClassCount,
        long teachingClassCount
) {
    public static AdminUserDetailResponse from(User user, long enrolledClassCount, long teachingClassCount) {
        return new AdminUserDetailResponse(
                user.getId(),
                user.getFullName(),
                user.getEmail(),
                user.getPhone(),
                user.getRole(),
                user.getStatus(),
                AdminUserLifecycleStatus.from(user),
                user.getStudentId(),
                user.getLecturerId(),
                user.getFaculty(),
                user.getCohort(),
                user.getEducationProgram(),
                user.getAcademicDegree(),
                user.getAcademicRank(),
                user.getPosition(),
                user.getCreatedAt(),
                enrolledClassCount,
                teachingClassCount
        );
    }
}
