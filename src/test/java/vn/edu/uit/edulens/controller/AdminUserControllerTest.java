package vn.edu.uit.edulens.controller;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import vn.edu.uit.edulens.config.SecurityConfig;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.entity.enums.UserStatus;
import vn.edu.uit.edulens.repository.PendingRegistrationRepository;
import vn.edu.uit.edulens.repository.UserRepository;
import vn.edu.uit.edulens.security.CustomUserDetailsService;
import vn.edu.uit.edulens.security.JwtAuthenticationFilter;
import vn.edu.uit.edulens.security.JwtTokenProvider;
import vn.edu.uit.edulens.service.AdminUserService;
import vn.edu.uit.edulens.service.AuthService;
import vn.edu.uit.edulens.service.EmailService;
import vn.edu.uit.edulens.service.UserService;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest({AdminUserController.class, AuthController.class, UserController.class})
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, JwtTokenProvider.class,
        CustomUserDetailsService.class, AdminUserService.class, UserService.class, AuthService.class})
class AdminUserControllerTest {

    private static final String USERS = "/api/v1/admin/users";

    @Autowired private MockMvc mvc;
    @Autowired private JwtTokenProvider tokens;
    @Autowired private PasswordEncoder passwords;
    @MockBean private UserRepository users;
    @MockBean private PendingRegistrationRepository registrations;
    @MockBean private EmailService email;

    private User admin;
    private User student;
    private String adminToken;
    private String studentToken;

    @BeforeEach
    void giveUsersSignedTokens() {
        admin = newUser("admin", Role.ROLE_ADMIN);
        student = newUser("student", Role.ROLE_STUDENT);
        student.setPasswordHash(passwords.encode("test-student-password"));
        when(users.findById(admin.getId())).thenReturn(Optional.of(admin));
        when(users.findById(student.getId())).thenReturn(Optional.of(student));
        when(users.findByEmailOrPhone(student.getEmail(), student.getEmail())).thenReturn(Optional.of(student));
        adminToken = "Bearer " + tokens.generateToken(admin);
        studentToken = "Bearer " + tokens.generateToken(student);
    }

    @Test
    void lockAppliesToIssuedTokenAndUnlockRestoresAccess() throws Exception {
        mvc.perform(get("/api/v1/users/me").header("Authorization", studentToken))
                .andExpect(status().isOk());
        mvc.perform(put(USERS + "/" + student.getId() + "/status").header("Authorization", studentToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"LOCKED\"}"))
                .andExpect(status().isForbidden());
        changeStatus(student.getId(), "LOCKED");
        changeStatus(student.getId(), "LOCKED");
        mvc.perform(get("/api/v1/users/me").header("Authorization", studentToken))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"student@example.test\",\"password\":\"test-student-password\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40301));
        changeStatus(student.getId(), "ACTIVE");
        mvc.perform(get("/api/v1/users/me").header("Authorization", studentToken))
                .andExpect(status().isOk());
        mvc.perform(put(USERS + "/" + admin.getId() + "/status").header("Authorization", adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"LOCKED\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(put(USERS + "/" + UUID.randomUUID() + "/status").header("Authorization", adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"LOCKED\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    @SuppressWarnings("unchecked")
    void usersFiltersPagesAndValidates() throws Exception {
        when(users.findAll(any(Specification.class), any(Pageable.class))).thenAnswer(call -> {
            Pageable page = call.getArgument(1);
            assertThat(page.getSort().stream().map(order -> order.getProperty()).toList())
                    .containsExactly("fullName", "id");
            return new PageImpl<>(List.of(student), page, 1);
        });

        mvc.perform(get(USERS).header("Authorization", adminToken)
                        .param("q", " An ").param("role", "ROLE_STUDENT").param("status", "ACTIVE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page").value(0))
                .andExpect(jsonPath("$.data.size").value(20))
                .andExpect(jsonPath("$.data.items[0].role").value("ROLE_STUDENT"))
                .andExpect(jsonPath("$.data.items[0].passwordHash").doesNotExist());
        for (String[] invalid : List.of(new String[]{"size", "101"}, new String[]{"page", "-1"},
                new String[]{"role", "WRONG"}, new String[]{"role", "ROLE_ADMIN"})) {
            mvc.perform(get(USERS).header("Authorization", adminToken).param(invalid[0], invalid[1]))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.success").value(false));
        }
        mvc.perform(put(USERS + "/" + student.getId() + "/status").header("Authorization", adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"WRONG\"}"))
                .andExpect(status().isBadRequest());
    }

    private void changeStatus(UUID userId, String statusName) throws Exception {
        mvc.perform(put(USERS + "/" + userId + "/status").header("Authorization", adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"" + statusName + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value(statusName));
    }

    private User newUser(String name, Role role) {
        return User.builder().id(UUID.randomUUID()).email(name + "@example.test")
                .fullName(name).role(role).status(UserStatus.ACTIVE).build();
    }
}
