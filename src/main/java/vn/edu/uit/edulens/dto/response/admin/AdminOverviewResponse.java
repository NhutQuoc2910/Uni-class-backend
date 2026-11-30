package vn.edu.uit.edulens.dto.response.admin;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

public record AdminOverviewResponse(
        long userCount,
        long classCount,
        long assignmentCount,
        long submissionCount,
        long studentCount,
        long lecturerCount,
        long activeUserCount,
        long lockedUserCount,
        long activeClassCount,
        long archivedClassCount,
        long materialCount,
        List<WeeklyCountPoint> weeklyNewUsers,
        List<WeeklyCountPoint> weeklyActivities,
        @JsonInclude(JsonInclude.Include.ALWAYS) Double overallAttendanceRate,
        long overallPresentCount,
        long overallExpectedCount,
        long closedSessionCount,
        long openSessionCount,
        List<DailyAttendancePoint> attendanceTrend,
        List<ScheduleHeatmapCell> scheduleHeatmap,
        long expectedSubmissionCount,
        long enrolledSubmittedCount,
        long onTimeSubmittedCount,
        long lateSubmittedCount,
        @JsonInclude(JsonInclude.Include.ALWAYS) Double submissionRate,
        long gradedFileSubmissionCount,
        long ungradedSubmissionCount,
        long directGradedCount,
        @JsonInclude(JsonInclude.Include.ALWAYS) Double gradingRate,
        List<RecentSessionSummary> recentSessions,
        long lowAttendanceClassCount,
        List<LowAttendanceClassSummary> lowAttendanceClasses
) {
}
