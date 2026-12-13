package vn.edu.uit.edulens.dto.request.admin;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import vn.edu.uit.edulens.entity.enums.VisibilityOverride;

import java.time.Instant;
import java.util.UUID;

public record AdminClassUpsertRequest(
        @NotBlank @Size(max = 50) String code,
        @NotBlank @Size(max = 255) String name,
        @NotNull UUID semesterId,
        @NotNull UUID lecturerId,
        @Size(max = 100) String room,
        @NotNull @Min(1) Integer maxStudents,
        Instant enrollmentOpenAt,
        Instant enrollmentCloseAt,
        VisibilityOverride visibilityOverride
) {}
