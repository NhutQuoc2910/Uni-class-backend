package vn.edu.uit.edulens.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.security.CustomUserDetails;

import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"spring.jpa.hibernate.ddl-auto=validate", "app.demo.seed-enabled=false"})
@AutoConfigureMockMvc
@Transactional
class AdminAcademicUnitPostgresIT {
    private static final String URL = "/api/v1/admin/academic-units";
    private static final String PUBLIC_URL = "/api/v1/auth/academic-units";
    private static final String STUDENT = "ROLE_STUDENT";
    private static final String LECTURER = "ROLE_LECTURER";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        AdminAcademicsAndExportPostgresIT.useDisposableDatabase(registry);
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate transactions;

    private final UUID actor = UUID.randomUUID();

    @Test
    void adminManagesStudentUnitAndAuditsOnlyActualChanges() throws Exception {
        int expected = largestNumber(STUDENT) + 1;
        JsonNode created = data(create(actor, """
                {"role":"ROLE_STUDENT","name":"  Ngành kiểm thử  ","facultyName":"Khoa mẫu",
                 "educationProgram":"Đại học chính quy"}
                """).andExpect(status().isCreated()).andExpect(jsonPath("$.data.name").value("Ngành kiểm thử"))
                .andExpect(jsonPath("$.data.lifecycleStatus").value("ACTIVE")));
        String key = created.path("key").asText();
        String code = created.path("code").asText();
        assertThat(key).isEqualTo("admin-student-" + code);
        assertThat(Integer.parseInt(code)).isEqualTo(expected);

        mvc.perform(get(PUBLIC_URL).param("role", STUDENT)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.key == '" + key + "')].code").value(org.hamcrest.Matchers.contains(code)));
        update(key, """
                {"name":"Ngành đổi tên","facultyName":"Khoa mới","educationProgram":"Đại học tài năng"}
                """).andExpect(status().isOk()).andExpect(jsonPath("$.data.code").value(code))
                .andExpect(jsonPath("$.data.educationProgram").value("Đại học tài năng"));
        update(key, "{\"name\":\"Ngành đổi tên\"}").andExpect(status().isOk());
        lifecycle(key, "archive").andExpect(status().isOk()).andExpect(jsonPath("$.data.lifecycleStatus").value("ARCHIVED"));
        lifecycle(key, "archive").andExpect(status().isOk());
        mvc.perform(get(PUBLIC_URL).param("role", STUDENT)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.key == '" + key + "')]").isEmpty());
        mvc.perform(get(URL).with(user(admin(actor))).param("role", STUDENT).param("lifecycleStatus", "ARCHIVED")
                        .param("page", "0").param("size", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].key").value(key))
                .andExpect(jsonPath("$.data.totalElements").value(1));
        lifecycle(key, "restore").andExpect(status().isOk()).andExpect(jsonPath("$.data.lifecycleStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.data.code").value(code));
        lifecycle(key, "restore").andExpect(status().isOk());

        assertThat(jdbc.queryForList("""
                SELECT action FROM admin_audit_events WHERE actor_id = ? AND resource_type = 'ACADEMIC_UNIT' AND target_id = ?
                """, String.class, actor, key)).containsExactlyInAnyOrder("CREATE", "UPDATE", "ARCHIVE", "RESTORE");
        assertThat(jdbc.queryForObject("""
                SELECT array_to_string(changed_fields, ',') FROM admin_audit_events
                WHERE actor_id = ? AND target_id = ? AND action = 'UPDATE'
                """, String.class, actor, key)).isEqualTo("name,facultyName,educationProgram");
    }

    @Test
    void roleFieldAndUnknownFieldsAreRejectedAndLecturerCanUseANameOnly() throws Exception {
        mvc.perform(get(URL)).andExpect(status().isUnauthorized());
        mvc.perform(get(URL).with(user("lecturer").roles("LECTURER"))).andExpect(status().isForbidden());
        mvc.perform(post(URL).with(user("student").roles("STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON).content(lecturerPayload("Tên đơn vị")))
                .andExpect(status().isForbidden());
        mvc.perform(get(URL).with(user(admin(actor))).param("size", "101")).andExpect(status().isBadRequest());
        mvc.perform(get(URL).with(user(admin(actor))).param("role", "ROLE_ADMIN")).andExpect(status().isBadRequest());
        create(actor, """
                {"role":"ROLE_ADMIN","name":"Tên đơn vị"}
                """).andExpect(status().isBadRequest());
        create(actor, """
                {"role":"ROLE_LECTURER","name":"Tên đơn vị","code":"01"}
                """).andExpect(status().isBadRequest());
        create(actor, """
                {"role":"ROLE_STUDENT","name":"Tên ngành","facultyName":"Khoa","educationProgram":"Giá trị lạ"}
                """).andExpect(status().isBadRequest());
        create(actor, """
                {"role":"ROLE_LECTURER","name":"Tên đơn vị","facultyName":"Khoa khác"}
                """).andExpect(status().isBadRequest());

        String key = data(create(actor, lecturerPayload("Tên đơn vị")).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.role").value(LECTURER))).path("key").asText();
        update(key, "{\"role\":\"ROLE_STUDENT\"}").andExpect(status().isBadRequest());
        update(key, "{\"code\":\"01\"}").andExpect(status().isBadRequest());
        update(key, "{\"name\":null}").andExpect(status().isBadRequest());
        update(key, "{\"educationProgram\":\"Đại học tài năng\"}").andExpect(status().isBadRequest());
        lifecycle("unknown-unit", "archive").andExpect(status().isNotFound());
        update(key, "{\"name\":\"Đơn vị mới\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("Đơn vị mới"));
    }

    @Test
    void archivedNumberIsStillReservedAndNumberOneHundredIsRejected() throws Exception {
        jdbc.update("""
                INSERT INTO academic_units (unit_key, role, unit_number, name, archived_at)
                VALUES ('test-unit-number-98', 'ROLE_LECTURER', 98, 'Mã 98', now())
                """);
        create(actor, lecturerPayload("Mã 99")).andExpect(status().isCreated()).andExpect(jsonPath("$.data.code").value("99"));
        create(actor, lecturerPayload("Mã 100")).andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_audit_events WHERE actor_id = ?", Integer.class, actor))
                .isOne();
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void auditAndCatalogChangeRollBackTogether() {
        String key = transactions.execute(transaction -> {
            try {
                String createdKey = data(create(actor, lecturerPayload("Đơn vị thử rollback"))
                        .andExpect(status().isCreated())).path("key").asText();
                assertThat(jdbc.queryForObject("""
                        SELECT count(*) FROM admin_audit_events WHERE actor_id = ? AND target_id = ?
                        """, Integer.class, actor, createdKey)).isOne();
                transaction.setRollbackOnly();
                return createdKey;
            } catch (Exception ex) {
                throw new AssertionError(ex);
            }
        });
        assertThat(jdbc.queryForObject("SELECT count(*) FROM academic_units WHERE unit_key = ?", Integer.class, key))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_audit_events WHERE actor_id = ?", Integer.class, actor))
                .isZero();
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void twoAdminsCreatingLecturerUnitsConcurrentlyReceiveDifferentCodes() throws Exception {
        int before = largestNumber(LECTURER);
        UUID second = UUID.randomUUID();
        var ready = new CyclicBarrier(2);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var one = workers.submit(() -> createAfterBarrier(ready, actor, "Đơn vị đồng thời 1"));
            var two = workers.submit(() -> createAfterBarrier(ready, second, "Đơn vị đồng thời 2"));
            assertThat(one.get(15, TimeUnit.SECONDS).path("code").asInt()).isIn(before + 1, before + 2);
            assertThat(two.get(15, TimeUnit.SECONDS).path("code").asInt()).isIn(before + 1, before + 2)
                    .isNotEqualTo(one.get().path("code").asInt());
        } finally {
            // Keep committed fixture numbers reserved while keeping the public catalog unchanged.
            jdbc.update("""
                    UPDATE academic_units SET archived_at = now()
                    WHERE unit_key IN (SELECT target_id FROM admin_audit_events WHERE actor_id IN (?, ?) AND action = 'CREATE')
                    """, actor, second);
        }
    }

    private JsonNode createAfterBarrier(CyclicBarrier ready, UUID admin, String name) throws Exception {
        ready.await(10, TimeUnit.SECONDS);
        return data(create(admin, lecturerPayload(name)).andExpect(status().isCreated()));
    }

    private int largestNumber(String role) {
        return jdbc.queryForObject("SELECT max(unit_number) FROM academic_units WHERE role = ?", Integer.class, role);
    }

    private ResultActions create(UUID admin, String payload) throws Exception {
        return mvc.perform(post(URL).with(user(admin(admin))).contentType(MediaType.APPLICATION_JSON).content(payload));
    }

    private ResultActions update(String key, String payload) throws Exception {
        return mvc.perform(patch(URL + "/{key}", key).with(user(admin(actor)))
                .contentType(MediaType.APPLICATION_JSON).content(payload));
    }

    private ResultActions lifecycle(String key, String action) throws Exception {
        return mvc.perform(put(URL + "/{key}/{action}", key, action).with(user(admin(actor))));
    }

    private JsonNode data(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsByteArray()).path("data");
    }

    private static String lecturerPayload(String name) {
        return """
                {"role":"ROLE_LECTURER","name":"%s"}
                """.formatted(name);
    }

    private CustomUserDetails admin(UUID id) {
        return new CustomUserDetails(User.builder().id(id).email(id + "@example.invalid").role(Role.ROLE_ADMIN)
                .passwordHash("unused").build());
    }
}
