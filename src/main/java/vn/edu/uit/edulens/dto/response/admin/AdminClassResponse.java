package vn.edu.uit.edulens.dto.response.admin;

import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.enums.ClassStatus;

import vn.edu.uit.edulens.entity.enums.EnrollmentVisibility;
import vn.edu.uit.edulens.entity.enums.VisibilityOverride;
import vn.edu.uit.edulens.service.ClassEnrollmentPolicy;

import java.time.Instant;
import java.util.UUID;

public record AdminClassResponse(
        UUID id, String code, String name, String semester, String lecturerName, ClassStatus status, long memberCount,
        UUID semesterId, UUID lecturerId, String room, int maxStudents, EnrollmentVisibility effectiveVisibility,
        VisibilityOverride visibilityOverride, Instant enrollmentOpenAt, Instant enrollmentCloseAt,
        boolean inheritsSemesterWindow
) {
    public static AdminClassResponse from(CourseClass course, long memberCount, Instant now) {
        var semester = course.getAcademicSemester();
        var lecturer = course.getLecturer();
        var window = ClassEnrollmentPolicy.window(course);
        return new AdminClassResponse(course.getId(), course.getCode(), course.getName(), course.getSemester(),
                course.lecturerDisplayName(), course.getStatus(), memberCount,
                semester == null ? null : semester.getId(), lecturer == null ? null : lecturer.getId(), course.getRoom(),
                course.getMaxStudents(), ClassEnrollmentPolicy.visibility(course, now), course.getVisibilityOverride(),
                window.openAt(), window.closeAt(), window.inherited());
    }
}
