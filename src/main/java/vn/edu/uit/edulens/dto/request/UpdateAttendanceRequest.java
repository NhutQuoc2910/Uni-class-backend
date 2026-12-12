package vn.edu.uit.edulens.dto.request;

import jakarta.validation.constraints.NotNull;
import vn.edu.uit.edulens.entity.enums.AttendanceStatus;

public record UpdateAttendanceRequest(@NotNull AttendanceStatus status) {}
