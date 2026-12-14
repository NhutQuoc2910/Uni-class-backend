package vn.edu.uit.edulens.dto.response.admin;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record AdminAuditEventResponse(UUID id, UUID actorId, String resourceType, String targetId,
                                      String action, Instant occurredAt, List<String> changedFields) {}
