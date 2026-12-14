package vn.edu.uit.edulens.service;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.contains;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static vn.edu.uit.edulens.AdminPrincipalFixture.adminPrincipal;

@SpringBootTest(properties = {"spring.jpa.hibernate.ddl-auto=validate", "app.demo.seed-enabled=false"})
@AutoConfigureMockMvc
class AdminAuditPostgresIT {
    private static final String URL = "/api/v1/admin/audit-events";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        AdminAcademicsAndExportPostgresIT.useDisposableDatabase(registry);
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired AdminAuditService audit;
    @Autowired TransactionTemplate transactions;

    @Test
    void onlyAdminsCanReadAndInvalidFiltersAreRejected() throws Exception {
        mvc.perform(get(URL)).andExpect(status().isUnauthorized());
        mvc.perform(get(URL).with(user("lecturer").roles("LECTURER"))).andExpect(status().isForbidden());
        mvc.perform(get(URL).with(adminPrincipal()).param("from", "2026-12-14T00:00:00Z")
                .param("to", "2026-12-13T00:00:00Z")).andExpect(status().isBadRequest());
        mvc.perform(get(URL).with(adminPrincipal()).param("actorId", "not-a-uuid")).andExpect(status().isBadRequest());
        mvc.perform(get(URL).with(adminPrincipal()).param("size", "101")).andExpect(status().isBadRequest());
    }

    @Test
    @Transactional
    void filtersAndPaginatesMostRecentFirstWithDeterministicTies() throws Exception {
        var actor = UUID.randomUUID();
        var one = UUID.fromString("00000000-0000-0000-0000-000000000031");
        var two = UUID.fromString("00000000-0000-0000-0000-000000000032");
        seed(one, actor, "CLASS", "UPDATE", "2026-12-14T08:00:00Z");
        seed(two, actor, "CLASS", "UPDATE", "2026-12-14T08:00:00Z");
        seed(UUID.randomUUID(), actor, "CLASS", "UPDATE", "2026-12-14T09:00:00Z");
        seed(UUID.randomUUID(), actor, "USER", "UPDATE", "2026-12-14T08:15:00Z");
        seed(UUID.randomUUID(), actor, "CLASS", "DELETE", "2026-12-14T08:30:00Z");
        seed(UUID.randomUUID(), UUID.randomUUID(), "CLASS", "UPDATE", "2026-12-14T08:45:00Z");
        for (int page = 0; page < 2; page++) {
            mvc.perform(get(URL).with(adminPrincipal()).param("actorId", actor.toString())
                            .param("resourceType", "CLASS").param("action", "UPDATE")
                            .param("from", "2026-12-14T08:00:00Z").param("to", "2026-12-14T09:00:00Z")
                            .param("page", Integer.toString(page)).param("size", "1"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalElements").value(2))
                    .andExpect(jsonPath("$.data.items[0].id").value((page == 0 ? two : one).toString()))
                    .andExpect(jsonPath("$.data.items[0].actorId").value(actor.toString()))
                    .andExpect(jsonPath("$.data.items[0].targetId").value("removed-target"))
                    .andExpect(jsonPath("$.data.items[0].changedFields", contains("name")))
                    .andExpect(jsonPath("$.data.items[0].occurredAt").value("2026-12-14T08:00:00Z"))
                    .andExpect(jsonPath("$.data.items[0].length()").value(7));
        }
    }

    @Test
    void exposesCommittedDeleteMetadataAndOmitsRolledBackEvents() throws Exception {
        var actor = UUID.randomUUID();
        var target = UUID.randomUUID().toString();
        transactions.executeWithoutResult(tx -> audit.record(actor, "CLASS", target, "DELETE", List.of()));
        transactions.executeWithoutResult(tx -> {
            audit.record(actor, "CLASS", "rolled-back", "UPDATE", List.of("name"));
            tx.setRollbackOnly();
        });
        mvc.perform(get(URL).with(adminPrincipal()).param("actorId", actor.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].targetId").value(target))
                .andExpect(jsonPath("$.data.items[0].action").value("DELETE"))
                .andExpect(jsonPath("$.data.items[0].changedFields").isEmpty());
    }

    private void seed(UUID id, UUID actor, String resource, String action, String time) {
        jdbc.update("""
                INSERT INTO admin_audit_events (id, actor_id, target_id, resource_type, action, occurred_at, changed_fields)
                VALUES (?, ?, 'removed-target', ?, ?, CAST(? AS timestamptz), ARRAY['name'])
                """, id, actor, resource, action, time);
    }
}
