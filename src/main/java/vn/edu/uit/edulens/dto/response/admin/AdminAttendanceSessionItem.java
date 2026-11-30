package vn.edu.uit.edulens.dto.response.admin;

import com.fasterxml.jackson.annotation.JsonInclude;
import vn.edu.uit.edulens.entity.enums.SessionStatus;

import java.time.Instant;
import java.util.UUID;

public record AdminAttendanceSessionItem(
        UUID sessionId,
        UUID classId,
        String classCode,
        String className,
        String semester,
        String lecturerName,
        SessionStatus status,
        Instant createdAt,
        @JsonInclude(JsonInclude.Include.ALWAYS) Instant closedAt,
        long presentCount,
        long expectedCount,
        @JsonInclude(JsonInclude.Include.ALWAYS) Double attendanceRate,
        boolean stale
) {
}
