package vn.edu.uit.edulens.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;
import vn.edu.uit.edulens.dto.response.admin.AdminAuditEventResponse;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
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

    public Page<AdminAuditEventResponse> findPage(Instant from, Instant to, String resourceType, String action,
                                                 UUID actorId, Pageable page) {
        var clauses = new ArrayList<String>();
        var values = new ArrayList<Object>();
        if (from != null) {
            clauses.add("occurred_at >= ?");
            values.add(OffsetDateTime.ofInstant(from, ZoneOffset.UTC));
        }
        if (to != null) {
            clauses.add("occurred_at < ?");
            values.add(OffsetDateTime.ofInstant(to, ZoneOffset.UTC));
        }
        if (resourceType != null) {
            clauses.add("resource_type = ?");
            values.add(resourceType);
        }
        if (action != null) {
            clauses.add("action = ?");
            values.add(action);
        }
        if (actorId != null) {
            clauses.add("actor_id = ?");
            values.add(actorId);
        }
        // Only fixed SQL fragments enter the where clause. Filter values are bound separately.
        String where = clauses.isEmpty() ? "" : " WHERE " + String.join(" AND ", clauses);
        long total = jdbc.queryForObject("SELECT count(*) FROM admin_audit_events" + where, Long.class, values.toArray());
        values.add(page.getPageSize());
        values.add(page.getOffset());
        List<AdminAuditEventResponse> rows = jdbc.query("""
                SELECT id, actor_id, resource_type, target_id, action, occurred_at, changed_fields
                FROM admin_audit_events
                """ + where + " ORDER BY occurred_at DESC, id DESC LIMIT ? OFFSET ?",
                (row, index) -> new AdminAuditEventResponse(row.getObject("id", UUID.class),
                        row.getObject("actor_id", UUID.class), row.getString("resource_type"),
                        row.getString("target_id"), row.getString("action"),
                        row.getObject("occurred_at", OffsetDateTime.class).toInstant(),
                        List.of((String[]) row.getArray("changed_fields").getArray())),
                values.toArray());
        return new PageImpl<>(rows, page, total);
    }
}
