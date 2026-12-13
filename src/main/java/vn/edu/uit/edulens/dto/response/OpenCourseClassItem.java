package vn.edu.uit.edulens.dto.response;

import vn.edu.uit.edulens.entity.enums.VisibilityOverride;

import java.time.Instant;
import java.util.UUID;

public record OpenCourseClassItem(
        UUID id, String code, String name, UUID semesterId, String semester, String room, String lecturerName,
        long enrolledCount, int maxStudents, boolean full, boolean enrolled, Instant enrollmentOpenAt,
        Instant enrollmentCloseAt, VisibilityOverride visibilityOverride, String scheduleSummary
) {}
