package vn.edu.uit.edulens.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.*;
import vn.edu.uit.edulens.entity.enums.AttendanceStatus;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class TodayScheduleItem {

    private UUID classId;

    private UUID scheduleId;

    private String classCode;

    private String className;

    private LocalDate date;

    private LocalTime startTime;

    private LocalTime endTime;

    private String room;

    private String scheduleType;

    private String occurrenceKey;
    private UUID attendanceSessionId;
    private String attendanceSessionStatus;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private AttendanceStatus studentAttendanceStatus;
}
