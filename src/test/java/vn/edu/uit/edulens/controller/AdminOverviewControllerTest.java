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
    void overviewRequiresAdmin() throws Exception {
        when(service.getOverview()).thenReturn(new AdminOverviewResponse(2, 3, 4, 1));
        mvc.perform(get(URL)).andExpect(status().isUnauthorized());
        mvc.perform(get(URL).with(user("student").roles("STUDENT"))).andExpect(status().isForbidden());
        mvc.perform(get(URL).with(user("lecturer").roles("LECTURER"))).andExpect(status().isForbidden());
        mvc.perform(get(URL).with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userCount").value(2))
                .andExpect(jsonPath("$.data.submissionCount").value(1));
    }
}
