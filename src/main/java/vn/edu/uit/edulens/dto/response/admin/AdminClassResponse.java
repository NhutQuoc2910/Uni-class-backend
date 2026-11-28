package vn.edu.uit.edulens.dto.response.admin;

import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.enums.ClassStatus;

import java.util.UUID;

public record AdminClassResponse(
        UUID id, String code, String name, String semester, String lecturerName, ClassStatus status, long memberCount
) {
    public static AdminClassResponse from(CourseClass course, long memberCount) {
        return new AdminClassResponse(course.getId(), course.getCode(), course.getName(), course.getSemester(),
                course.getLecturer().getFullName(), course.getStatus(), memberCount);
    }
}
