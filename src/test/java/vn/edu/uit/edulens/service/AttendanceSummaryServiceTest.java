package vn.edu.uit.edulens.service;

import org.junit.jupiter.api.Test;
import vn.edu.uit.edulens.dto.response.AttendanceSummaryResponse;
import vn.edu.uit.edulens.entity.ClassSchedule;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.ScheduleException;
import vn.edu.uit.edulens.entity.enums.ScheduleExceptionStatus;
import vn.edu.uit.edulens.entity.enums.ScheduleExceptionType;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class AttendanceSummaryServiceTest {
    private final CourseClass course = CourseClass.builder().id(UUID.randomUUID()).build();
    private final LocalDate start = LocalDate.of(2026, 1, 5);

    @Test
    void countsCompletedLessonsAtTheEndTimeAndAppliesOnlyPublishedChanges() {
        ClassSchedule schedule = series(9);
        var movedDate = start.plusWeeks(1).plusDays(1);
        var changes = List.of(
                exception(schedule, ScheduleExceptionType.CANCELLED, start, null, ScheduleExceptionStatus.PUBLISHED),
                exception(schedule, ScheduleExceptionType.MODIFIED, start.plusWeeks(1), movedDate,
                        ScheduleExceptionStatus.PUBLISHED),
                exception(schedule, ScheduleExceptionType.MAKEUP, null, start.plusDays(3),
                        ScheduleExceptionStatus.PUBLISHED),
                exception(schedule, ScheduleExceptionType.CANCELLED, start.plusWeeks(2), null,
                        ScheduleExceptionStatus.DRAFT));
        var calendar = new ClassAttendanceSchedule(List.of(schedule), changes);

        assertThat(calendar.plannedCount()).isEqualTo(10);
        assertThat(calendar.completedCount(movedDate.atTime(10, 59).atZone(ScheduleService.SCHOOL_ZONE).toInstant()))
                .isEqualTo(1);
        assertThat(calendar.completedCount(movedDate.atTime(11, 0).atZone(ScheduleService.SCHOOL_ZONE).toInstant()))
                .isEqualTo(2);
        assertThat(calendar.on(start.plusWeeks(1))).isEmpty();
        assertThat(calendar.on(movedDate)).containsOnlyKeys(ScheduleService.regularKey(schedule.getId(), start.plusWeeks(1)));
        assertThat(calendar.completedCount(start.plusWeeks(6).atTime(11, 0).atZone(ScheduleService.SCHOOL_ZONE).toInstant()))
                .isEqualTo(7);
    }

    @Test
    void matchesLegacySessionOnlyWhenItsTimestampIdentifiesOneLesson() {
        var schedule = series(0);
        var during = start.atTime(10, 0).atZone(ScheduleService.SCHOOL_ZONE).toInstant();
        var calendar = new ClassAttendanceSchedule(List.of(schedule), List.of());

        assertThat(calendar.resolveLegacy(during).getOccurrenceKey())
                .isEqualTo(ScheduleService.regularKey(schedule.getId(), start));
        assertThat(calendar.resolveLegacy(during.plusSeconds(3600))).isNull();
        assertThat(new ClassAttendanceSchedule(List.of(schedule, series(0)), List.of()).resolveLegacy(during))
                .isNull();
        assertThat(calendar.resolve("schedule/legacy/" + start)).isNull();
    }

    @Test
    void countsLongSchedulesWithoutExpandingEveryWeek() {
        var calendar = new ClassAttendanceSchedule(List.of(series(10_000_000)), List.of());
        assertThat(calendar.plannedCount()).isEqualTo(10_000_001);
        assertThat(calendar.completedCount(start.plusWeeks(5).atTime(11, 0).atZone(ScheduleService.SCHOOL_ZONE).toInstant()))
                .isEqualTo(6);
    }

    @Test
    void roundsAfterSummingWeightedCountsAndUsesRecordedAbsenceForWarnings() {
        var first = AttendanceSummaryResponse.of(10, 7, 5, 80, 140, 20, 200);
        var second = AttendanceSummaryResponse.of(5, 3, 1, 2, 6, 0, 10);
        assertThat(first.rate()).isEqualTo(57.1);
        assertThat(first.plus(second).rate()).isEqualTo(56.2);
        assertThat(first.exceedsAbsenceThreshold()).isFalse();
        assertThat(AttendanceSummaryResponse.of(5, 2, 0, 0, 2, 0, 5).rate()).isZero();
        assertThat(AttendanceSummaryResponse.EMPTY.rate()).isNull();
    }

    private ClassSchedule series(long weeks) {
        return ClassSchedule.builder().id(UUID.randomUUID()).courseClass(course)
                .dayOfWeek(start.getDayOfWeek().getValue()).startDate(start).endDate(start.plusWeeks(weeks))
                .startTime(LocalTime.of(9, 0)).endTime(LocalTime.of(11, 0)).build();
    }

    private ScheduleException exception(ClassSchedule schedule, ScheduleExceptionType type, LocalDate original,
                                        LocalDate replacement, ScheduleExceptionStatus status) {
        return ScheduleException.builder().id(UUID.randomUUID()).courseClass(course).classSchedule(schedule)
                .exceptionType(type).status(status).originalDate(original).occurrenceDate(replacement)
                .startTime(LocalTime.of(9, 0)).endTime(LocalTime.of(11, 0)).build();
    }
}
