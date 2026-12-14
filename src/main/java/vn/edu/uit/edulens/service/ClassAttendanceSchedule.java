package vn.edu.uit.edulens.service;

import vn.edu.uit.edulens.dto.response.TodayScheduleItem;
import vn.edu.uit.edulens.entity.ClassSchedule;
import vn.edu.uit.edulens.entity.ScheduleException;
import vn.edu.uit.edulens.entity.enums.ScheduleExceptionStatus;
import vn.edu.uit.edulens.entity.enums.ScheduleExceptionType;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class ClassAttendanceSchedule {
    private final Map<UUID, ClassSchedule> regular = new HashMap<>();
    private final Map<String, ScheduleException> changes = new HashMap<>();
    private final Map<String, TodayScheduleItem> makeups = new HashMap<>();

    ClassAttendanceSchedule(List<ClassSchedule> schedules, List<ScheduleException> exceptions) {
        for (ClassSchedule schedule : schedules) regular.put(schedule.getId(), schedule);
        for (ScheduleException exception : exceptions) {
            if (exception.getStatus() != ScheduleExceptionStatus.PUBLISHED) continue;
            if (exception.getExceptionType() == ScheduleExceptionType.MAKEUP) {
                makeups.put(ScheduleService.makeupKey(exception.getId()), ScheduleService.makeupOccurrence(exception));
            } else if (exception.getClassSchedule() != null) {
                var schedule = regular.get(exception.getClassSchedule().getId());
                if (schedule != null && ScheduleService.isScheduledOn(schedule, exception.getOriginalDate())) {
                    changes.put(ScheduleService.regularKey(schedule.getId(), exception.getOriginalDate()), exception);
                }
            }
        }
    }

    long plannedCount() {
        return regular.values().stream().mapToLong(s -> regularCount(s, s.getEndDate())).sum()
                - changes.values().stream().filter(e -> e.getExceptionType() == ScheduleExceptionType.CANCELLED).count()
                + makeups.size();
    }

    long completedCount(Instant asOf) {
        LocalDate today = asOf.atZone(ScheduleService.SCHOOL_ZONE).toLocalDate();
        long result = 0;
        for (ClassSchedule schedule : regular.values()) {
            result += regularCount(schedule, today.minusDays(1));
            if (ScheduleService.isScheduledOn(schedule, today)
                    && !atSchool(today, schedule.getEndTime()).isAfter(asOf)) {
                result++;
            }
        }
        for (var entry : changes.entrySet()) {
            var exception = entry.getValue();
            var schedule = regular.get(exception.getClassSchedule().getId());
            if (!atSchool(exception.getOriginalDate(), schedule.getEndTime()).isAfter(asOf)) result--;
            if (completed(resolve(entry.getKey()), asOf)) result++;
        }
        return result + makeups.values().stream().filter(item -> completed(item, asOf)).count();
    }

    private static long regularCount(ClassSchedule schedule, LocalDate through) {
        LocalDate last = through.isBefore(schedule.getEndDate()) ? through : schedule.getEndDate();
        LocalDate start = schedule.getStartDate();
        int offset = Math.floorMod(schedule.getDayOfWeek() - start.getDayOfWeek().getValue(), 7);
        long days = ChronoUnit.DAYS.between(start, last);
        return days < offset ? 0 : 1 + (days - offset) / 7;
    }

    TodayScheduleItem resolve(String key) {
        if (key.startsWith("makeup/")) return makeups.get(key);
        String[] parts = key.split("/", -1);
        if (parts.length != 3 || !"schedule".equals(parts[0])) return null;
        try {
            var schedule = regular.get(UUID.fromString(parts[1]));
            var originalDate = LocalDate.parse(parts[2]);
            if (schedule == null || !ScheduleService.isScheduledOn(schedule, originalDate)) return null;
            var item = ScheduleService.regularOccurrence(schedule, originalDate, changes.get(key));
            return item.getOccurrenceKey() == null ? null : item;
        } catch (IllegalArgumentException | DateTimeException invalidKey) {
            return null;
        }
    }

    Map<String, TodayScheduleItem> on(LocalDate date) {
        Map<String, TodayScheduleItem> result = new HashMap<>();
        for (ClassSchedule schedule : regular.values()) {
            if (!ScheduleService.isScheduledOn(schedule, date)) continue;
            var item = resolve(ScheduleService.regularKey(schedule.getId(), date));
            if (item != null && date.equals(item.getDate())) result.put(item.getOccurrenceKey(), item);
        }
        for (var entry : changes.entrySet()) {
            var exception = entry.getValue();
            if (date.equals(exception.getOccurrenceDate()) && !date.equals(exception.getOriginalDate())
                    && exception.getExceptionType() == ScheduleExceptionType.MODIFIED) {
                var item = resolve(entry.getKey());
                result.put(item.getOccurrenceKey(), item);
            }
        }
        for (var item : makeups.values()) {
            if (date.equals(item.getDate())) result.put(item.getOccurrenceKey(), item);
        }
        return result;
    }

    TodayScheduleItem resolveLegacy(Instant createdAt) {
        if (createdAt == null) return null;
        LocalDate date = createdAt.atZone(ScheduleService.SCHOOL_ZONE).toLocalDate();
        TodayScheduleItem match = null;
        for (var item : on(date).values()) {
            Instant starts = atSchool(date, item.getStartTime());
            Instant ends = atSchool(date, item.getEndTime());
            if (createdAt.isBefore(starts) || !createdAt.isBefore(ends)) continue;
            if (match != null) return null;
            match = item;
        }
        return match;
    }

    static boolean completed(TodayScheduleItem item, Instant asOf) {
        return item != null && !atSchool(item.getDate(), item.getEndTime()).isAfter(asOf);
    }

    private static Instant atSchool(LocalDate date, LocalTime time) {
        return date.atTime(time).atZone(ScheduleService.SCHOOL_ZONE).toInstant();
    }
}
