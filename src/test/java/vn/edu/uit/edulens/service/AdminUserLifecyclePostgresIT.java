package vn.edu.uit.edulens.service;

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
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.security.CustomUserDetails;
import vn.edu.uit.edulens.security.JwtTokenProvider;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"spring.jpa.hibernate.ddl-auto=validate", "app.demo.seed-enabled=false"})
@AutoConfigureMockMvc
@Transactional
class AdminUserLifecyclePostgresIT {
    private static final String URL = "/api/v1/admin/users";
    private final UUID actor = UUID.randomUUID();

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtTokenProvider tokens;
    @Autowired com.fasterxml.jackson.databind.ObjectMapper json;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        AdminAcademicsAndExportPostgresIT.useDisposableDatabase(registry);
    }

    @Test
    void profilePatchDistinguishesOmittedFieldsAndNullAndAuditsOnlyActualChanges() throws Exception {
        UUID student = account(Role.ROLE_STUDENT, "Sinh viên thử", "+84987654321");
        UUID lecturer = account(Role.ROLE_LECTURER, "Giảng viên thử", "+84912345678");
        change(student, "{\"fullName\":\" Tên mới \"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fullName").value("Tên mới"))
                .andExpect(jsonPath("$.data.phone").value("+84987654321"));
        change(student, "{\"phone\":null}").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fullName").value("Tên mới"));
        assertThat(jdbc.queryForObject("SELECT phone FROM users WHERE id = ?", String.class, student)).isNull();
        change(student, "{\"phone\":null}").andExpect(status().isOk());
        change(student, "{\"academicDegree\":null}").andExpect(status().isBadRequest());
        change(student, "{\"fullName\":null}").andExpect(status().isBadRequest());
        change(student, "{\"email\":\"another@gmail.com\"}").andExpect(status().isBadRequest());
        change(student, "{\"role\":\"ROLE_ADMIN\"}").andExpect(status().isBadRequest());
        change(student, "{\"studentId\":\"SV2600000\"}").andExpect(status().isBadRequest());
        change(student, "{\"phone\":\"+84912345678\"}").andExpect(status().isConflict());
        change(lecturer, "{\"academicDegree\":\"Tiến sĩ\",\"position\":\"Giảng viên\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.academicDegree").value("Tiến sĩ"))
                .andExpect(jsonPath("$.data.position").value("Giảng viên"));
        assertThat(jdbc.queryForList("""
                SELECT array_to_string(changed_fields, ',') FROM admin_audit_events
                WHERE actor_id = ? AND target_id = ? AND action = 'UPDATE'
                """, String.class, actor, student.toString())).containsExactlyInAnyOrder("fullName", "phone");
    }

    @Test
    void archiveDisablesExistingJwtKeepsMembershipAndRestoreLeavesTheUserLocked() throws Exception {
        UUID student = account(Role.ROLE_STUDENT, "Sinh viên lưu trữ", null);
        UUID lecturer = account(Role.ROLE_LECTURER, "Chủ lớp", null);
        UUID course = course(lecturer);
        jdbc.update("INSERT INTO class_members (id, class_id, student_id, joined_at) VALUES (?, ?, ?, now())",
                UUID.randomUUID(), course, student);
        String token = tokens.generateToken(User.builder().id(student).email(email(student)).role(Role.ROLE_STUDENT).build());
        mvc.perform(get("/api/v1/users/me").header("Authorization", "Bearer " + token)).andExpect(status().isOk());

        lifecycle(student, "archive").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("LOCKED"))
                .andExpect(jsonPath("$.data.lifecycleStatus").value("ARCHIVED"));
        lifecycle(student, "archive").andExpect(status().isOk());
        mvc.perform(get("/api/v1/users/me").header("Authorization", "Bearer " + token)).andExpect(status().isUnauthorized());
        statusChange(student, "ACTIVE").andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM class_members WHERE class_id = ? AND student_id = ?",
                Integer.class, course, student)).isOne();

        lifecycle(student, "restore").andExpect(status().isOk()).andExpect(jsonPath("$.data.lifecycleStatus").value("LOCKED"));
        lifecycle(student, "restore").andExpect(status().isOk());
        mvc.perform(get("/api/v1/users/me").header("Authorization", "Bearer " + token)).andExpect(status().isUnauthorized());
        statusChange(student, "ACTIVE").andExpect(status().isOk()).andExpect(jsonPath("$.data.lifecycleStatus").value("ACTIVE"));
        statusChange(student, "ACTIVE").andExpect(status().isOk());
        mvc.perform(get("/api/v1/users/me").header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        lifecycle(lecturer, "archive").andExpect(status().isConflict());
        assertThat(jdbc.queryForList("""
                SELECT action FROM admin_audit_events WHERE actor_id = ? AND target_id = ?
                """, String.class, actor, student.toString())).containsExactlyInAnyOrder("ARCHIVE", "RESTORE", "UNLOCK");
    }

    @Test
    void reportsAndPickersExcludeArchivedUsersUnlessExplicitlyRequested() throws Exception {
        UUID student = account(Role.ROLE_STUDENT, "Archived probe", null);
        long before = usersOnDashboard();
        lifecycle(student, "archive").andExpect(status().isOk());
        mvc.perform(get(URL).with(user(admin())).param("q", email(student))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty());
        mvc.perform(get(URL).with(user(admin())).param("q", email(student)).param("status", "LOCKED"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items").isEmpty());
        mvc.perform(get(URL).with(user(admin())).param("q", email(student)).param("lifecycleStatus", "ACTIVE"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items").isEmpty());
        mvc.perform(get(URL).with(user(admin())).param("q", email(student)).param("lifecycleStatus", "ARCHIVED"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].lifecycleStatus").value("ARCHIVED"));
        mvc.perform(get(URL).with(user(admin())).param("status", "ACTIVE").param("lifecycleStatus", "ARCHIVED"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/admin/search").with(user(admin())).param("q", email(student)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items").isEmpty());
        assertThat(csv(student, null)).doesNotContain(email(student));
        assertThat(csv(student, "ARCHIVED")).contains(email(student), "Đã lưu trữ");
        assertThat(usersOnDashboard()).isEqualTo(before - 1);
    }

    private long usersOnDashboard() throws Exception {
        byte[] response = mvc.perform(get("/api/v1/admin/overview").with(user(admin())))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        return json.readTree(response).path("data").path("userCount").asLong();
    }

    private String csv(UUID target, String filter) throws Exception {
        var request = get("/api/v1/admin/exports/users").with(user(admin())).param("q", email(target));
        if (filter != null) request.param("lifecycleStatus", filter);
        return mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private ResultActions change(UUID userId, String json) throws Exception {
        return mvc.perform(patch(URL + "/{id}", userId).with(user(admin())).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions lifecycle(UUID userId, String action) throws Exception {
        return mvc.perform(put(URL + "/{id}/{action}", userId, action).with(user(admin())));
    }

    private ResultActions statusChange(UUID userId, String status) throws Exception {
        return mvc.perform(put(URL + "/{id}/status", userId).with(user(admin())).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"" + status + "\"}"));
    }

    private UUID account(Role role, String name, String phone) {
        UUID id = UUID.randomUUID();
        boolean student = role == Role.ROLE_STUDENT;
        String code = student ? "SV9606087" : "GV9603087";
        jdbc.update("""
                INSERT INTO users (id, email, phone, full_name, password_hash, role, status, otp_failed_attempts,
                                   created_at, updated_at, academic_issue_year, academic_unit_key, student_id, lecturer_id)
                VALUES (?, ?, ?, ?, 'unused', ?, 'ACTIVE', 0, now(), now(), 2096, ?, ?, ?)
                """, id, email(id), phone, name, role.name(), student ? "major-information-systems" : "faculty-information-systems",
                student ? code : null, student ? null : code);
        return id;
    }

    private UUID course(UUID lecturer) {
        UUID semester = UUID.randomUUID();
        UUID course = UUID.randomUUID();
        jdbc.update("INSERT INTO semesters (id, name, status, created_at, updated_at) VALUES (?, ?, 'ACTIVE', now(), now())",
                semester, "Archive probe " + semester);
        jdbc.update("""
                INSERT INTO classes (id, lecturer_id, code, name, semester, semester_id, invite_code, status, created_at)
                VALUES (?, ?, 'TEST', 'Test class', ?, ?, ?, 'ACTIVE', now())
                """, course, lecturer, "Archive probe " + semester, semester, course.toString().substring(0, 12));
        return course;
    }

    private String email(UUID id) {
        return id + "@example.invalid";
    }

    private CustomUserDetails admin() {
        return new CustomUserDetails(User.builder().id(actor).email(email(actor)).role(Role.ROLE_ADMIN)
                .passwordHash("unused").build());
    }
}
