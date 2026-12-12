package vn.edu.uit.edulens.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import vn.edu.uit.edulens.config.SecurityConfig;
import vn.edu.uit.edulens.security.CustomUserDetailsService;
import vn.edu.uit.edulens.security.JwtAuthenticationFilter;
import vn.edu.uit.edulens.security.JwtTokenProvider;
import vn.edu.uit.edulens.repository.AdminSearchRepository;

import vn.edu.uit.edulens.dto.response.admin.AdminSearchItem;

import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = AdminSearchController.class)
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, AdminRequestExceptionHandler.class})
class AdminSearchControllerTest {

    @Autowired private MockMvc mvc;
    @MockBean private AdminSearchRepository searches;
    @MockBean private CustomUserDetailsService users;
    @MockBean private JwtTokenProvider tokens;

    @Test
    void onlyAdminsCanSearch() throws Exception {
        String path = "/api/v1/admin/search";
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        for (String role : List.of("STUDENT", "LECTURER")) {
            mvc.perform(get(path).with(user("user").roles(role))).andExpect(status().isForbidden());
        }
        var item = new AdminSearchItem(AdminSearchItem.Type.CLASS, UUID.randomUUID(), "Điện tử", "NT118 · HK2");
        when(searches.search("NT118")).thenReturn(List.of(item));
        mvc.perform(get(path).param("q", "NT118").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].length()").value(4))
                .andExpect(jsonPath("$.data.items[0].type").value("CLASS"))
                .andExpect(jsonPath("$.data.items[0].id").value(item.id().toString()))
                .andExpect(jsonPath("$.data.items[0].title").value("Điện tử"))
                .andExpect(jsonPath("$.data.items[0].subtitle").value("NT118 · HK2"));
    }
}
