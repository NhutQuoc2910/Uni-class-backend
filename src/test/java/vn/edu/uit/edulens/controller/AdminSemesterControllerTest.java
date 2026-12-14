package vn.edu.uit.edulens.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import vn.edu.uit.edulens.config.SecurityConfig;
import vn.edu.uit.edulens.security.CustomUserDetailsService;
import vn.edu.uit.edulens.security.JwtAuthenticationFilter;
import vn.edu.uit.edulens.security.JwtTokenProvider;
import vn.edu.uit.edulens.dto.response.admin.AdminSemesterArchiveResponse;
import vn.edu.uit.edulens.service.SemesterArchiveService;
import vn.edu.uit.edulens.service.SemesterService;

import java.util.UUID;

import static vn.edu.uit.edulens.AdminPrincipalFixture.adminPrincipal;
import static org.mockito.Mockito.when;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest({AdminSemesterController.class, SemesterController.class})
@Import({SecurityConfig.class, JwtAuthenticationFilter.class})
class AdminSemesterControllerTest {
    @Autowired MockMvc mvc;
    @MockBean SemesterService semesters;
    @MockBean SemesterArchiveService archive;
    @MockBean JwtTokenProvider jwt;
    @MockBean CustomUserDetailsService users;

    @Test
    void catalogRoleAndAuthenticationRules() throws Exception {
        mvc.perform(get("/api/v1/admin/semesters").with(user("lecturer").roles("LECTURER")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/admin/semesters").with(adminPrincipal()))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/semesters")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/semesters").with(user("student").roles("STUDENT")))
                .andExpect(status().isOk());
    }

    @Test
    void malformedUuidEnumAndDateReturnInvalidInputEnvelope() throws Exception {
        var admin = adminPrincipal();
        mvc.perform(get("/api/v1/admin/semesters").param("status", "invalid").with(admin))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(40000));
        mvc.perform(delete("/api/v1/admin/semesters/not-a-uuid").with(admin))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(40000));
        mvc.perform(post("/api/v1/admin/semesters").with(admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Test\",\"startDate\":\"2026-13-01\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(40000));
    }
    @Test
    void archiveRequiresAdminAndReturnsBothCounts() throws Exception {
        UUID id = UUID.randomUUID();
        String url = "/api/v1/admin/semesters/{id}/archive";
        when(archive.archiveNow(vn.edu.uit.edulens.AdminPrincipalFixture.ADMIN_ID, id)).thenReturn(new AdminSemesterArchiveResponse(2, 3));
        mvc.perform(post(url, id)).andExpect(status().isUnauthorized());
        mvc.perform(post(url, id).with(user("lecturer").roles("LECTURER")))
                .andExpect(status().isForbidden());
        mvc.perform(post(url, id).with(user("student").roles("STUDENT")))
                .andExpect(status().isForbidden());
        mvc.perform(post(url, id).with(adminPrincipal()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.archivedClassCount").value(2))
                .andExpect(jsonPath("$.data.closedSessionCount").value(3));
    }

}
