package vn.edu.uit.edulens.dto.response.admin;

import com.fasterxml.jackson.annotation.JsonInclude;
import vn.edu.uit.edulens.dto.response.AttendanceSummaryResponse;

import java.util.UUID;

public record AdminAttendanceResponse(
        UUID classId, String classCode, String className, long closedSessionCount, long presentCount,
        long expectedCount, @JsonInclude(JsonInclude.Include.ALWAYS) Double attendanceRate,
        AttendanceSummaryResponse attendanceSummary
) {
    public AdminAttendanceResponse(
        UUID classId, String classCode, String className, long closedSessionCount, long presentCount,
        long expectedCount, Double attendanceRate
    ) {
        this(classId, classCode, className, closedSessionCount, presentCount, expectedCount, attendanceRate,
                AttendanceSummaryResponse.EMPTY);
    }
}
