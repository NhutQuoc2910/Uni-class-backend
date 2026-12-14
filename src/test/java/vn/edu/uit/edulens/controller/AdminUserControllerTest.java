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
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.PendingRegistrationRepository;
import vn.edu.uit.edulens.repository.UserRepository;
import vn.edu.uit.edulens.security.CustomUserDetailsService;
import vn.edu.uit.edulens.security.JwtAuthenticationFilter;
import vn.edu.uit.edulens.security.JwtTokenProvider;
import vn.edu.uit.edulens.service.AdminUserService;
import vn.edu.uit.edulens.service.AcademicCodeIssuer;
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
@Import({vn.edu.uit.edulens.config.LifecycleClockConfig.class, SecurityConfig.class, JwtAuthenticationFilter.class, JwtTokenProvider.class,
        CustomUserDetailsService.class, AdminUserService.class, UserService.class, AuthService.class})
class AdminUserControllerTest {

    private static final String USERS = "/api/v1/admin/users";

    @Autowired private MockMvc mvc;
    @Autowired private JwtTokenProvider tokens;
    @Autowired private PasswordEncoder passwords;
    @MockBean private vn.edu.uit.edulens.service.AdminUserProvisioningService provisioning;
    @MockBean private vn.edu.uit.edulens.service.AdminAuditService audit;
    @MockBean private UserRepository users;
    @MockBean private ClassMemberRepository classMembers;
    @MockBean private CourseClassRepository courseClasses;
    @MockBean private PendingRegistrationRepository registrations;
    @MockBean private vn.edu.uit.edulens.repository.NotificationEventStore notifications;
    @MockBean private vn.edu.uit.edulens.repository.AttendanceSessionRepository attendanceSessions;
    @MockBean private EmailService email;
    @MockBean private AcademicCodeIssuer academicCodes;
    @MockBean private vn.edu.uit.edulens.service.FileAccessService fileAccess;

    private User admin;
    private User student;
    private User lecturer;
    private String adminToken;
    private String studentToken;
    private String lecturerToken;

    @BeforeEach
    void giveUsersSignedTokens() {
        admin = newUser("admin", Role.ROLE_ADMIN);
        student = newUser("student", Role.ROLE_STUDENT);
        student.setStudentId("24520118");
        student.setFaculty("Kỹ thuật Phần mềm");
        student.setCohort("K19");
        student.setPasswordHash(passwords.encode("test-student-password"));
        lecturer = newUser("lecturer", Role.ROLE_LECTURER);
        lecturer.setLecturerId("GV009");
        lecturer.setFaculty("Khoa học Máy tính");
        lecturer.setAcademicDegree("Thạc sĩ");
        when(users.findForUpdateById(any(UUID.class))).thenAnswer(call -> users.findById(call.getArgument(0)));
        when(users.findById(admin.getId())).thenReturn(Optional.of(admin));
        when(users.findById(student.getId())).thenReturn(Optional.of(student));
        when(users.findById(lecturer.getId())).thenReturn(Optional.of(lecturer));
        when(users.findByEmailOrPhone(student.getEmail(), student.getEmail())).thenReturn(Optional.of(student));
        adminToken = "Bearer " + tokens.generateToken(admin);
        studentToken = "Bearer " + tokens.generateToken(student);
        lecturerToken = "Bearer " + tokens.generateToken(lecturer);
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

    @Test
    @SuppressWarnings("unchecked")
    void listUsersReturnsLecturerIdAndDetailEnforcesRoleAndExcludesAdmin() throws Exception {
        when(users.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(lecturer, student)));
        when(classMembers.countByStudentId(student.getId())).thenReturn(3L);
        when(courseClasses.countByLecturerId(lecturer.getId())).thenReturn(2L);

        mvc.perform(get(USERS).header("Authorization", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].lecturerId").value("GV009"))
                .andExpect(jsonPath("$.data.items[1].studentId").value("24520118"))
                .andExpect(jsonPath("$.data.items[1].lecturerId").doesNotExist());

        mvc.perform(get(USERS + "/" + lecturer.getId()).header("Authorization", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lecturerId").value("GV009"))
                .andExpect(jsonPath("$.data.faculty").value("Khoa học Máy tính"))
                .andExpect(jsonPath("$.data.academicDegree").value("Thạc sĩ"))
                .andExpect(jsonPath("$.data.teachingClassCount").value(2))
                .andExpect(jsonPath("$.data.enrolledClassCount").value(0));

        mvc.perform(get(USERS + "/" + student.getId()).header("Authorization", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.studentId").value("24520118"))
                .andExpect(jsonPath("$.data.cohort").value("K19"))
                .andExpect(jsonPath("$.data.enrolledClassCount").value(3));

        mvc.perform(get(USERS + "/" + admin.getId()).header("Authorization", adminToken))
                .andExpect(status().isNotFound());
        mvc.perform(get(USERS + "/" + UUID.randomUUID()).header("Authorization", adminToken))
                .andExpect(status().isNotFound());
        mvc.perform(get(USERS + "/" + student.getId()).header("Authorization", studentToken))
                .andExpect(status().isForbidden());
        mvc.perform(get(USERS + "/" + student.getId()).header("Authorization", lecturerToken))
                .andExpect(status().isForbidden());
        mvc.perform(get(USERS + "/" + student.getId()))
                .andExpect(status().isUnauthorized());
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
