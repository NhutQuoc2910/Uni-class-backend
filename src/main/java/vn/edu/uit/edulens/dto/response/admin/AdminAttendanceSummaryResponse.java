package vn.edu.uit.edulens.dto.response.admin;

import com.fasterxml.jackson.annotation.JsonInclude;
import vn.edu.uit.edulens.dto.response.AttendanceSummaryResponse;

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
        List<String> availableSemesters,
        AttendanceSummaryResponse attendanceSummary
) {
    public AdminAttendanceSummaryResponse(
        long openSessionCount,
        long staleOpenSessionCount,
        long closedSessionCount,
        long overallPresentCount,
        long overallExpectedCount,
        Double overallAttendanceRate,
        long lowAttendanceClassCount,
        long highAbsenceStudentCount,
        List<String> availableSemesters
    ) {
        this(openSessionCount, staleOpenSessionCount, closedSessionCount, overallPresentCount, overallExpectedCount,
                overallAttendanceRate, lowAttendanceClassCount, highAbsenceStudentCount, availableSemesters,
                AttendanceSummaryResponse.EMPTY);
    }
}
