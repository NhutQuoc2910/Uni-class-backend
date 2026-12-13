package vn.edu.uit.edulens.dto.request.admin;

import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public record AdminClassMemberRequest(@NotNull UUID studentId, boolean allowOverCapacity) {}
