package vn.edu.uit.edulens.service;

import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.Semester;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.entity.enums.EnrollmentVisibility;
import vn.edu.uit.edulens.entity.enums.SemesterStatus;
import vn.edu.uit.edulens.entity.enums.VisibilityOverride;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;

import java.time.Instant;
import java.time.LocalDate;

public final class ClassEnrollmentPolicy {
    private ClassEnrollmentPolicy() {}

    public record Window(Instant openAt, Instant closeAt, boolean inherited) {}

    public static boolean isConfigured(Semester semester) {
        return semester.getStartDate() != null && semester.getEndDate() != null
                && semester.getEnrollmentOpenAt() != null && semester.getEnrollmentCloseAt() != null
                && semester.getAutoArchiveAt() != null;
    }

    public static boolean isSelectable(Semester semester, Instant now) {
        return semester != null && semester.getStatus() != SemesterStatus.ARCHIVED
                && isConfigured(semester) && now.isBefore(semester.getAutoArchiveAt());
    }

    public static SemesterStatus effectiveStatus(Semester semester, Instant now) {
        if (semester.getStatus() == SemesterStatus.ARCHIVED || !isConfigured(semester)) {
            return semester.getStatus();
        }
        LocalDate today = now.atZone(ScheduleService.SCHOOL_ZONE).toLocalDate();
        return today.isBefore(semester.getStartDate()) ? SemesterStatus.UPCOMING : SemesterStatus.ACTIVE;
    }

    public static Window window(CourseClass course) {
        return window(course.getAcademicSemester(), course.getEnrollmentOpenAt(), course.getEnrollmentCloseAt());
    }

    private static Window window(Semester semester, Instant openAt, Instant closeAt) {
        if (openAt == null && closeAt == null) {
            return semester == null ? new Window(null, null, true)
                    : new Window(semester.getEnrollmentOpenAt(), semester.getEnrollmentCloseAt(), true);
        }
        return new Window(openAt, closeAt, false);
    }

    public static void validateWindow(Semester semester, Instant openAt, Instant closeAt) {
        Window window = window(semester, openAt, closeAt);
        if (window.openAt() == null || window.closeAt() == null
                || !window.openAt().isBefore(window.closeAt())
                || window.closeAt().isAfter(semester.getAutoArchiveAt())) {
            throw new AppException(ErrorCode.INVALID_INPUT,
                    "Giờ mở đăng ký phải trước giờ đóng và giờ đóng không được sau mốc lưu trữ");
        }
    }

    public static EnrollmentVisibility visibility(CourseClass course, Instant now) {
        if (course.getStatus() == ClassStatus.ARCHIVED || !isSelectable(course.getAcademicSemester(), now)
                || course.getVisibilityOverride() == VisibilityOverride.FORCE_PRIVATE) {
            return EnrollmentVisibility.PRIVATE;
        }
        if (course.getVisibilityOverride() == VisibilityOverride.FORCE_PUBLIC) {
            return EnrollmentVisibility.PUBLIC;
        }
        Window window = window(course);
        return !now.isBefore(window.openAt()) && now.isBefore(window.closeAt())
                ? EnrollmentVisibility.PUBLIC : EnrollmentVisibility.PRIVATE;
    }
}
