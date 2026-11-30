package vn.edu.uit.edulens.dto.response.admin;

import vn.edu.uit.edulens.entity.ClassSchedule;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

public record AdminClassScheduleItem(
        UUID id,
        Integer dayOfWeek,
        LocalTime startTime,
        LocalTime endTime,
        String room,
        LocalDate startDate,
        LocalDate endDate
) {
    public static AdminClassScheduleItem from(ClassSchedule schedule) {
        return new AdminClassScheduleItem(
                schedule.getId(),
                schedule.getDayOfWeek(),
                schedule.getStartTime(),
                schedule.getEndTime(),
                schedule.getRoom(),
                schedule.getStartDate(),
                schedule.getEndDate()
        );
    }
}
