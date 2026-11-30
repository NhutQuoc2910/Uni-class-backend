package vn.edu.uit.edulens.dto.response.admin;

import com.fasterxml.jackson.annotation.JsonInclude;
import vn.edu.uit.edulens.entity.enums.SessionStatus;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record AdminAttendanceSessionDetailResponse(
        UUID sessionId,
        UUID classId,
        String classCode,
        String className,
        String semester,
        @JsonInclude(JsonInclude.Include.ALWAYS) String room,
        String lecturerName,
        SessionStatus status,
        Instant createdAt,
        @JsonInclude(JsonInclude.Include.ALWAYS) Instant closedAt,
        long presentCount,
        long expectedCount,
        long absentCount,
        @JsonInclude(JsonInclude.Include.ALWAYS) Double attendanceRate,
        boolean stale,
        @JsonInclude(JsonInclude.Include.ALWAYS) String wifiBssid,
        @JsonInclude(JsonInclude.Include.ALWAYS) Double latitude,
        @JsonInclude(JsonInclude.Include.ALWAYS) Double longitude,
        @JsonInclude(JsonInclude.Include.ALWAYS) Double radiusMeters,
        List<AdminSessionAttendeeItem> attendees
) {
}
