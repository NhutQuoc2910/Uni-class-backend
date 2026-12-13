package vn.edu.uit.edulens.dto.request.admin;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.time.Instant;
import java.time.LocalDate;

public record AdminSemesterRequest(
        @NotBlank String name,
        @NotNull LocalDate startDate,
        @NotNull LocalDate endDate,
        @NotNull Instant enrollmentOpenAt,
        @NotNull Instant enrollmentCloseAt,
        @NotNull Instant autoArchiveAt
) {}
