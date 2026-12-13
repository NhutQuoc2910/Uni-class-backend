package vn.edu.uit.edulens.dto.response.admin;

import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.entity.enums.EnrollmentVisibility;
import vn.edu.uit.edulens.entity.enums.VisibilityOverride;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record AdminClassDetailResponse(
        UUID id,
        String code,
        String name,
        String semester,
        String lecturerName,
        ClassStatus status,
        long memberCount,
        String room,
        AdminAttendanceResponse attendance,
        String inviteCode,
        Instant createdAt,
        long assignmentCount,
        long materialCount,
        long openSessionCount,
        List<AdminClassScheduleItem> schedules,
        List<AdminClassMemberItem> members,
        UUID semesterId, UUID lecturerId, int maxStudents, EnrollmentVisibility effectiveVisibility,
        VisibilityOverride visibilityOverride, Instant enrollmentOpenAt, Instant enrollmentCloseAt,
        boolean inheritsSemesterWindow
) {
    public static AdminClassDetailResponse from(
            AdminClassResponse course,
            String room,
            AdminAttendanceResponse stats,
            String inviteCode,
            Instant createdAt,
            long assignmentCount,
            long materialCount,
            long openSessionCount,
            List<AdminClassScheduleItem> schedules,
            List<AdminClassMemberItem> members
    ) {
        return new AdminClassDetailResponse(
                course.id(),
                course.code(),
                course.name(),
                course.semester(),
                course.lecturerName(),
                course.status(),
                course.memberCount(),
                room,
                stats,
                inviteCode,
                createdAt,
                assignmentCount,
                materialCount,
                openSessionCount,
                schedules,
                members,
                course.semesterId(), course.lecturerId(), course.maxStudents(), course.effectiveVisibility(),
                course.visibilityOverride(), course.enrollmentOpenAt(), course.enrollmentCloseAt(), course.inheritsSemesterWindow()
        );
    }
}
