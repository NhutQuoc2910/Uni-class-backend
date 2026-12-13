package vn.edu.uit.edulens.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import vn.edu.uit.edulens.config.SecurityConfig;
import vn.edu.uit.edulens.dto.response.admin.AdminOverviewResponse;
import vn.edu.uit.edulens.security.CustomUserDetailsService;
import vn.edu.uit.edulens.security.JwtAuthenticationFilter;
import vn.edu.uit.edulens.security.JwtTokenProvider;
import vn.edu.uit.edulens.service.AdminOverviewService;

import java.util.List;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(AdminOverviewController.class)
@Import({SecurityConfig.class, JwtAuthenticationFilter.class})
class AdminOverviewControllerTest {

    private static final String URL = "/api/v1/admin/overview";

    @Autowired private MockMvc mvc;
    @MockBean private JwtTokenProvider jwtTokenProvider;
    @MockBean private CustomUserDetailsService userDetailsService;
    @MockBean private AdminOverviewService service;

    @Test
    void rejectsMalformedSemesterId() throws Exception {
        mvc.perform(get(URL).with(user("admin").roles("ADMIN")).param("semesterId", "abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40000));
    }

    @Test
    void overviewRequiresAdminAndPassesOptionalSemester() throws Exception {
        AdminOverviewResponse sample = new AdminOverviewResponse(
                2, 3, 4, 1,
                1, 1, 2, 0,
                2, 1, 5,
                List.of(), List.of(),
                85.5, 17, 20, 2, 1,
                List.of(), List.of(),
                4, 2, 1, 1, 50.0,
                1, 0, 1, 100.0,
                List.of(), 0, List.of()
        );
        when(service.getOverview(null, null)).thenReturn(sample);
        when(service.getOverview("HK1", null)).thenReturn(sample);

        mvc.perform(get(URL)).andExpect(status().isUnauthorized());
        mvc.perform(get(URL).with(user("student").roles("STUDENT"))).andExpect(status().isForbidden());
        mvc.perform(get(URL).with(user("lecturer").roles("LECTURER"))).andExpect(status().isForbidden());
        mvc.perform(get(URL).with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userCount").value(2))
                .andExpect(jsonPath("$.data.submissionCount").value(1))
                .andExpect(jsonPath("$.data.overallAttendanceRate").value(85.5));

        mvc.perform(get(URL).with(user("admin").roles("ADMIN")).param("semester", "HK1"))
                .andExpect(status().isOk());
        verify(service).getOverview("HK1", null);
    }
}
