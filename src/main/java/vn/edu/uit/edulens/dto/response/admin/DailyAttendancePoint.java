package vn.edu.uit.edulens.dto.response.admin;

import com.fasterxml.jackson.annotation.JsonInclude;

public record DailyAttendancePoint(
        String date,
        long sessionCount,
        long presentCount,
        long expectedCount,
        @JsonInclude(JsonInclude.Include.ALWAYS) Double attendanceRate
) {
}
