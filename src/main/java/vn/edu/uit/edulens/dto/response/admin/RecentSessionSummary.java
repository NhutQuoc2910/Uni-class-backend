package vn.edu.uit.edulens.dto.response.admin;

import com.fasterxml.jackson.annotation.JsonInclude;
import vn.edu.uit.edulens.entity.enums.SessionStatus;

import java.time.Instant;
import java.util.UUID;

public record RecentSessionSummary(
        UUID sessionId,
        UUID classId,
        String classCode,
        String className,
        String lecturerName,
        SessionStatus status,
        Instant createdAt,
        Instant closedAt,
        long presentCount,
        long expectedCount,
        @JsonInclude(JsonInclude.Include.ALWAYS) Double attendanceRate
) {
}
