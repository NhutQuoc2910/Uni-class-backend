package vn.edu.uit.edulens.dto.response.admin;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

public record AdminAttendanceSummaryResponse(
        long openSessionCount,
        long staleOpenSessionCount,
        long closedSessionCount,
        long overallPresentCount,
        long overallExpectedCount,
        @JsonInclude(JsonInclude.Include.ALWAYS) Double overallAttendanceRate,
        long lowAttendanceClassCount,
        long highAbsenceStudentCount,
        List<String> availableSemesters
) {
}
