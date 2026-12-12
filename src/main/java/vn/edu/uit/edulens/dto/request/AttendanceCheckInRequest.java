package vn.edu.uit.edulens.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

import java.util.UUID;

@Builder
@Jacksonized
public record AttendanceCheckInRequest(
        @NotNull UUID sessionId,
        @NotBlank @Size(max = 255) String deviceId,
        AttendanceLocationRequest location
) {}
