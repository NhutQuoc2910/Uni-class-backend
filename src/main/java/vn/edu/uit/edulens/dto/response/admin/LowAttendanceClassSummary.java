package vn.edu.uit.edulens.dto.response.admin;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.UUID;

public record LowAttendanceClassSummary(
        UUID classId,
        String classCode,
        String className,
        String lecturerName,
        long closedSessionCount,
        long presentCount,
        long expectedCount,
        @JsonInclude(JsonInclude.Include.ALWAYS) Double attendanceRate,
        @JsonInclude(JsonInclude.Include.ALWAYS) Double absenceRate
) {
}
