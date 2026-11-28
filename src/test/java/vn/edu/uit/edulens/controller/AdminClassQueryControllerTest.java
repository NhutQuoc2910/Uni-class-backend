package vn.edu.uit.edulens.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.test.web.servlet.MockMvc;
import vn.edu.uit.edulens.config.SecurityConfig;
import vn.edu.uit.edulens.repository.AttendanceSessionRepository;
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.security.CustomUserDetailsService;
import vn.edu.uit.edulens.security.JwtAuthenticationFilter;
import vn.edu.uit.edulens.security.JwtTokenProvider;
import vn.edu.uit.edulens.service.AdminAttendanceStatsService;
import vn.edu.uit.edulens.service.AdminClassArchiveService;
import vn.edu.uit.edulens.service.AdminClassQueryService;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest({AdminClassController.class, AdminAttendanceController.class})
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, AdminClassQueryService.class,
        AdminAttendanceStatsService.class})
class AdminClassQueryControllerTest {
    @Autowired private MockMvc mvc;
    @MockBean private JwtTokenProvider tokens;
    @MockBean private CustomUserDetailsService users;
    @MockBean private AdminClassArchiveService archive;
    @MockBean private CourseClassRepository classes;
    @MockBean private ClassMemberRepository members;
    @MockBean private AttendanceSessionRepository sessions;

    @Test
    @SuppressWarnings("unchecked")
    void returnsAvailableSemestersEvenOnEmptyPage() throws Exception {
        when(classes.findAll(any(Specification.class), any(Pageable.class))).thenAnswer(call -> {
            Pageable page = call.getArgument(1);
            assertThat(page.getSort().stream().map(order -> order.getProperty()).toList())
                    .containsExactly("code", "id");
            return Page.empty(page);
        });
        when(classes.findAvailableSemesters()).thenReturn(List.of("HK2", "HK1"));

        for (String route : List.of("classes", "attendance-by-class")) {
            mvc.perform(get("/api/v1/admin/" + route).with(user("admin").roles("ADMIN"))
                            .param("semester", "HK1").param("page", "4").param("size", "10"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.items").isEmpty())
                    .andExpect(jsonPath("$.data.availableSemesters[0]").value("HK2"))
                    .andExpect(jsonPath("$.data.page").value(4))
                    .andExpect(jsonPath("$.data.size").value(10));
        }
    }

    @Test
    void queryRejectsInvalidStatusesAndMissingClass() throws Exception {
        mvc.perform(get("/api/v1/admin/classes").with(user("admin").roles("ADMIN"))
                        .param("status", "WRONG"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/admin/classes/" + UUID.randomUUID()).with(user("admin").roles("ADMIN")))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/admin/attendance-by-class").with(user("student").roles("STUDENT")))
                .andExpect(status().isForbidden());
    }
}
