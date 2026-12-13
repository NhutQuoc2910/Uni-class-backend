package vn.edu.uit.edulens.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import vn.edu.uit.edulens.config.SecurityConfig;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.security.CustomUserDetails;
import vn.edu.uit.edulens.security.CustomUserDetailsService;
import vn.edu.uit.edulens.security.JwtAuthenticationFilter;
import vn.edu.uit.edulens.security.JwtTokenProvider;
import vn.edu.uit.edulens.service.AssignmentService;
import vn.edu.uit.edulens.service.AttendanceService;
import vn.edu.uit.edulens.service.ClassEnrollmentService;
import vn.edu.uit.edulens.service.ClassService;
import vn.edu.uit.edulens.service.LecturerClassMemberService;
import vn.edu.uit.edulens.service.ScheduleService;

import java.util.UUID;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(ClassController.class)
@Import({SecurityConfig.class, JwtAuthenticationFilter.class})
class ClassEnrollmentControllerTest {
    private static final String CLASSES = "/api/v1/classes";
    @Autowired MockMvc mvc;
    @MockBean private ClassEnrollmentService enrollment;
    @MockBean private vn.edu.uit.edulens.service.ClassWriteRequestService classWrites;
    @MockBean private LecturerClassMemberService lecturerMembers;

    @MockBean JwtTokenProvider tokens;
    @MockBean CustomUserDetailsService users;
    @MockBean ClassService classes;
    @MockBean AssignmentService assignments;
    @MockBean AttendanceService attendance;
    @MockBean ScheduleService schedule;

    @Test
    void legacyJoinReturnsGoneForAllAuthenticatedRolesAndAnyBody() throws Exception {
        for (Role role : Role.values()) {
            for (String body : new String[]{"", "{", "{\"inviteCode\":\"LEG-ACY\"}"}) {
                mvc.perform(post(CLASSES + "/join").with(user(account(role)))
                                .contentType(MediaType.APPLICATION_JSON).content(body))
                        .andExpect(status().isGone()).andExpect(jsonPath("$.code").value(41000));
            }
        }
        mvc.perform(post(CLASSES + "/join")).andExpect(status().isUnauthorized());
    }

    @Test
    void openEnrollAndLeaveRequireStudentRole() throws Exception {
        UUID classId = UUID.randomUUID();
        for (Role role : new Role[]{Role.ROLE_LECTURER, Role.ROLE_ADMIN}) {
            mvc.perform(get(CLASSES + "/open").with(user(account(role))))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(40300));
            mvc.perform(post(CLASSES + "/{id}/enroll", classId).with(user(account(role))))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(40300));
            mvc.perform(delete(CLASSES + "/{id}/leave", classId).with(user(account(role))))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(40300));
        }
    }

    @Test
    void onlyLecturersCanUseTheMemberAddRoute() throws Exception {
        UUID classId = UUID.randomUUID();
        for (Role role : new Role[]{Role.ROLE_STUDENT, Role.ROLE_ADMIN}) {
            mvc.perform(post(CLASSES + "/{id}/members", classId).with(user(account(role)))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"studentCode\":\"SV2606000\"}"))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(40300));
        }
        mvc.perform(post(CLASSES + "/{id}/members", classId).with(user(account(Role.ROLE_LECTURER)))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"studentCode\":\"SV2606\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(40000));
    }

    @Test
    void invalidSemesterIdHasTheSameErrorInBothLists() throws Exception {
        for (String path : new String[]{CLASSES, CLASSES + "/open"}) {
            mvc.perform(get(path).with(user(account(Role.ROLE_STUDENT))).param("semesterId", "abc"))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(40000));
        }
    }

    private CustomUserDetails account(Role role) {
        return new CustomUserDetails(User.builder().id(UUID.randomUUID())
                .email(role.name() + "@test.example").role(role).build());
    }
}
