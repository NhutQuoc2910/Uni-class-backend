package vn.edu.uit.edulens.dto.response.admin;

public record ScheduleHeatmapCell(
        int dayOfWeek,
        int slot,
        long classCount
) {
}
