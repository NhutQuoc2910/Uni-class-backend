package vn.edu.uit.edulens.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

@Builder
@Jacksonized
public record OpenAttendanceSessionRequest(
        @NotBlank @Size(max = 80) String occurrenceKey,
        AttendanceLocationRequest location
) {}
