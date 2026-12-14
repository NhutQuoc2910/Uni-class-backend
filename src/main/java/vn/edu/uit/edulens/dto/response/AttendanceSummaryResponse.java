package vn.edu.uit.edulens.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;

public record AttendanceSummaryResponse(
        long plannedLessonCount,
        long completedLessonCount,
        long closedSessionCount,
        long presentCount,
        long expectedCount,
        long recordedAbsentCount,
        long plannedExpectedCount,
        @JsonInclude(JsonInclude.Include.ALWAYS) Double rate
) {
    public static final AttendanceSummaryResponse EMPTY = of(0, 0, 0, 0, 0, 0, 0);

    public static AttendanceSummaryResponse of(long planned, long completed, long closed, long present,
                                                long expected, long absent, long plannedExpected) {
        return new AttendanceSummaryResponse(planned, completed, closed, present, expected, absent,
                plannedExpected, percentage(present, expected));
    }

    public AttendanceSummaryResponse plus(AttendanceSummaryResponse other) {
        return of(plannedLessonCount + other.plannedLessonCount, completedLessonCount + other.completedLessonCount,
                closedSessionCount + other.closedSessionCount, presentCount + other.presentCount,
                expectedCount + other.expectedCount, recordedAbsentCount + other.recordedAbsentCount,
                plannedExpectedCount + other.plannedExpectedCount);
    }

    public boolean exceedsAbsenceThreshold() {
        return plannedExpectedCount > 0 && recordedAbsentCount > plannedExpectedCount / 5;
    }

    public Double absenceRate() {
        return percentage(recordedAbsentCount, plannedExpectedCount);
    }

    private static Double percentage(long count, long total) {
        return total == 0 ? null : Math.round(count * 1000.0 / total) / 10.0;
    }
}
