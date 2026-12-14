package vn.edu.uit.edulens.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import vn.edu.uit.edulens.config.LifecycleClockConfig;
import org.springframework.test.web.servlet.MockMvc;
import vn.edu.uit.edulens.config.SecurityConfig;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.entity.enums.SessionStatus;
import vn.edu.uit.edulens.repository.AttendanceSessionRepository;
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.security.CustomUserDetailsService;
import vn.edu.uit.edulens.security.JwtAuthenticationFilter;
import vn.edu.uit.edulens.security.JwtTokenProvider;
import vn.edu.uit.edulens.service.AdminClassLearningQueryService;
import vn.edu.uit.edulens.service.AdminClassMemberService;
import vn.edu.uit.edulens.service.AdminClassArchiveService;
import vn.edu.uit.edulens.service.AdminClassQueryService;

import java.util.Optional;
import java.util.UUID;

import static vn.edu.uit.edulens.AdminPrincipalFixture.adminPrincipal;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(AdminClassController.class)
@Import({LifecycleClockConfig.class, SecurityConfig.class, JwtAuthenticationFilter.class, AdminClassArchiveService.class})
class AdminClassArchiveControllerTest {
    @MockBean private AdminClassLearningQueryService classLearning;

    @MockBean private AdminClassMemberService classMembers;
    @MockBean private vn.edu.uit.edulens.service.ClassWriteRequestService writeRequests;

    @MockBean
    private vn.edu.uit.edulens.service.AdminClassManagementService classManagementService;

    @Autowired private MockMvc mvc;
    @MockBean private JwtTokenProvider tokens;
    @MockBean private CustomUserDetailsService users;
    @MockBean private AdminClassQueryService query;
    @MockBean private CourseClassRepository classes;
    @MockBean private ClassMemberRepository members;
    @MockBean private vn.edu.uit.edulens.repository.UserRepository userRepository;
    @MockBean private vn.edu.uit.edulens.service.AdminAuditService audit;
    private static final UUID LECTURER_ID = UUID.randomUUID();
    @MockBean private AttendanceSessionRepository sessions;

    @Test
    void archiveReturnsConflictForOpenSessionThenIsIdempotent() throws Exception {
        UUID id = UUID.randomUUID();
        String path = "/api/v1/admin/classes/" + id + "/archive";
        CourseClass course = CourseClass.builder().id(id).code("NT118")
                .lecturer(User.builder().id(LECTURER_ID).fullName("Người dạy").build()).build();
        when(classes.findForUpdateById(id)).thenReturn(Optional.of(course));
        when(sessions.existsByCourseClassIdAndStatus(id, SessionStatus.OPEN)).thenReturn(true, false);

        mvc.perform(put(path).with(user("lecturer").roles("LECTURER"))).andExpect(status().isForbidden());
        mvc.perform(put(path).with(adminPrincipal())).andExpect(status().isConflict());
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(put(path).with(adminPrincipal()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("ARCHIVED"));
        }
    }

    @Test
    void restoreRequiresAdminAndIsIdempotent() throws Exception {
        UUID id = UUID.randomUUID();
        UUID missingId = UUID.randomUUID();
        String path = "/api/v1/admin/classes/" + id + "/restore";
        CourseClass course = CourseClass.builder().id(id).code("NT118")
                .status(ClassStatus.ARCHIVED)
                .lecturer(User.builder().id(LECTURER_ID).fullName("Người dạy").build()).build();
        when(classes.findForUpdateById(id)).thenReturn(Optional.of(course));
        when(classes.findForUpdateById(missingId)).thenReturn(Optional.empty());
        when(members.countByCourseClassId(id)).thenReturn(5L);
        when(userRepository.lockUnarchivedLecturer(LECTURER_ID)).thenReturn(Optional.of(LECTURER_ID));

        mvc.perform(put(path)).andExpect(status().isUnauthorized());
        mvc.perform(put(path).with(user("student").roles("STUDENT"))).andExpect(status().isForbidden());
        mvc.perform(put(path).with(user("lecturer").roles("LECTURER"))).andExpect(status().isForbidden());
        mvc.perform(put("/api/v1/admin/classes/" + missingId + "/restore").with(adminPrincipal()))
                .andExpect(status().isNotFound());

        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(put(path).with(adminPrincipal()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                    .andExpect(jsonPath("$.data.memberCount").value(5));
        }
    }
}
