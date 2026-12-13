package vn.edu.uit.edulens.dto.response.admin;

import vn.edu.uit.edulens.entity.enums.SemesterStatus;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record AdminSemesterResponse(
        UUID id, String name, LocalDate startDate, LocalDate endDate,
        Instant enrollmentOpenAt, Instant enrollmentCloseAt, Instant autoArchiveAt,
        SemesterStatus status, SemesterStatus effectiveStatus, Instant archivedAt,
        long classCount, long activeClassCount, boolean requiresConfiguration, boolean defaultSelected
) {}
