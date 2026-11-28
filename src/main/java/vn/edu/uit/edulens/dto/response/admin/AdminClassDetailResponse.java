package vn.edu.uit.edulens.dto.response.admin;

import vn.edu.uit.edulens.entity.enums.ClassStatus;

import java.util.UUID;

public record AdminClassDetailResponse(
        UUID id, String code, String name, String semester, String lecturerName, ClassStatus status, long memberCount,
        String room, AdminAttendanceResponse attendance
) {
    public static AdminClassDetailResponse from(AdminClassResponse course, String room, AdminAttendanceResponse stats) {
        return new AdminClassDetailResponse(course.id(), course.code(), course.name(), course.semester(),
                course.lecturerName(), course.status(), course.memberCount(), room, stats);
    }
}
