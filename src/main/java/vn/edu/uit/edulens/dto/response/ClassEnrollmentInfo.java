package vn.edu.uit.edulens.dto.response;

import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.enums.EnrollmentVisibility;
import vn.edu.uit.edulens.service.ClassEnrollmentPolicy;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record ClassEnrollmentInfo(
        UUID semesterId,
        LocalDate semesterStartDate,
        LocalDate semesterEndDate,
        int maxStudents,
        EnrollmentVisibility effectiveVisibility,
        Instant enrollmentOpenAt,
        Instant enrollmentCloseAt,
        boolean canLeave
) {
    public static ClassEnrollmentInfo from(CourseClass course, Instant now, boolean currentStudent) {
        var semester = course.getAcademicSemester();
        var window = ClassEnrollmentPolicy.window(course);
        var visibility = ClassEnrollmentPolicy.visibility(course, now);
        return new ClassEnrollmentInfo(semester == null ? null : semester.getId(),
                semester == null ? null : semester.getStartDate(), semester == null ? null : semester.getEndDate(),
                course.getMaxStudents(), visibility, window.openAt(), window.closeAt(),
                currentStudent && visibility == EnrollmentVisibility.PUBLIC);
    }
}
