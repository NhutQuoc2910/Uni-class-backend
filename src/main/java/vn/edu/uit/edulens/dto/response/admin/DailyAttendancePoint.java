package vn.edu.uit.edulens.dto.response.admin;

import com.fasterxml.jackson.annotation.JsonInclude;
import vn.edu.uit.edulens.dto.response.AttendanceSummaryResponse;

public record DailyAttendancePoint(
        String date,
        long sessionCount,
        long presentCount,
        long expectedCount,
        @JsonInclude(JsonInclude.Include.ALWAYS) Double attendanceRate,
        AttendanceSummaryResponse attendanceSummary
) {
    public DailyAttendancePoint(
        String date,
        long sessionCount,
        long presentCount,
        long expectedCount,
        Double attendanceRate
    ) {
        this(date, sessionCount, presentCount, expectedCount, attendanceRate, AttendanceSummaryResponse.EMPTY);
    }
}
