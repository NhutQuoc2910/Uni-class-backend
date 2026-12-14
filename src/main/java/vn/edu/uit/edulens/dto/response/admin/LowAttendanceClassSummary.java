package vn.edu.uit.edulens.dto.response.admin;

import com.fasterxml.jackson.annotation.JsonInclude;
import vn.edu.uit.edulens.dto.response.AttendanceSummaryResponse;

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
        @JsonInclude(JsonInclude.Include.ALWAYS) Double absenceRate,
        AttendanceSummaryResponse attendanceSummary
) {
    public LowAttendanceClassSummary(
        UUID classId,
        String classCode,
        String className,
        String lecturerName,
        long closedSessionCount,
        long presentCount,
        long expectedCount,
        Double attendanceRate,
        Double absenceRate
    ) {
        this(classId, classCode, className, lecturerName, closedSessionCount, presentCount, expectedCount,
                attendanceRate, absenceRate, AttendanceSummaryResponse.EMPTY);
    }
}
