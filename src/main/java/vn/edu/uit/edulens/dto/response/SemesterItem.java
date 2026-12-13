package vn.edu.uit.edulens.dto.response;

import vn.edu.uit.edulens.entity.enums.SemesterStatus;

import java.time.LocalDate;
import java.util.UUID;

public record SemesterItem(UUID id, String name, LocalDate startDate, LocalDate endDate, SemesterStatus status) {}
