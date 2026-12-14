package vn.edu.uit.edulens.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class AdminAuditRepository {
    private final JdbcTemplate jdbc;

    public void insert(UUID actorId, String resourceType, String targetId, String action, Instant occurredAt,
                       List<String> changedFields) {
        jdbc.update("""
                INSERT INTO admin_audit_events
                    (id, actor_id, resource_type, target_id, action, occurred_at, changed_fields)
                VALUES (gen_random_uuid(), ?, ?, ?, ?, ?, ?)
                """, actorId, resourceType, targetId, action, OffsetDateTime.ofInstant(occurredAt, ZoneOffset.UTC),
                new SqlArrayValue("text", changedFields.toArray()));
    }
}
