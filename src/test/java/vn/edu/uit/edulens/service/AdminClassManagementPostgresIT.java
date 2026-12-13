package vn.edu.uit.edulens.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.entity.Semester;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.entity.enums.UserStatus;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.SemesterRepository;
import vn.edu.uit.edulens.repository.UserRepository;

import java.time.Clock;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"spring.jpa.hibernate.ddl-auto=validate", "app.demo.seed-enabled=false"})
@AutoConfigureMockMvc
@Transactional
class AdminClassManagementPostgresIT {
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        AdminAcademicsAndExportPostgresIT.useDisposableDatabase(registry);
    }

    @Autowired MockMvc mvc;
    @Autowired SemesterRepository semesters;
    @Autowired CourseClassRepository classes;
    @Autowired UserRepository users;
    @MockBean Clock clock;

    @BeforeEach
    void setTime() {
        when(clock.instant()).thenReturn(ClassEnrollmentPolicyTest.OPEN);
    }

    @Test
    void adminCreatesActiveClassWithAnInheritedWindowAndStoredInviteCode() throws Exception {
        var semester = saveConfiguredSemester();
        User lecturer = lecturer(UserStatus.ACTIVE);
        String code = "SEM-" + UUID.randomUUID().toString().substring(0, 8);
        mvc.perform(post("/api/v1/admin/classes").with(user("admin").roles("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON).content(payload(semester.getId(), lecturer.getId(), code, "")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.code").value(code))
                .andExpect(jsonPath("$.data.semesterId").value(semester.getId().toString()))
                .andExpect(jsonPath("$.data.lecturerId").value(lecturer.getId().toString()))
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.effectiveVisibility").value("PUBLIC"))
                .andExpect(jsonPath("$.data.enrollmentCloseAt").value("2026-12-08T02:00:00Z"))
                .andExpect(jsonPath("$.data.inheritsSemesterWindow").value(true));
        var saved = classes.findByLecturerId(lecturer.getId()).getFirst();
        assertThat(saved.getInviteCode()).matches("[A-Z0-9]{3}-[A-Z0-9]{3}");
        assertThat(saved.getEnrollmentOpenAt()).isNull();
    }

    @Test
    void rejectsNonAdminOneSidedWindowAndInactiveLecturer() throws Exception {
        var semester = saveConfiguredSemester();
        var lecturer = lecturer(UserStatus.LOCKED);
        String input = payload(semester.getId(), lecturer.getId(), "SEM-INVALID", "");
        mvc.perform(post("/api/v1/admin/classes").with(user("lecturer").roles("LECTURER"))
                        .contentType(MediaType.APPLICATION_JSON).content(input))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/admin/classes").with(user("admin").roles("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON).content(input))
                .andExpect(status().isBadRequest());
        lecturer.setStatus(UserStatus.ACTIVE);
        users.flush();
        mvc.perform(post("/api/v1/admin/classes").with(user("admin").roles("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload(semester.getId(), lecturer.getId(), "SEM-INVALID", ",\"enrollmentOpenAt\":\"2026-12-08T01:00:00Z\"")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(40000));
        assertThat(classes.findByLecturerId(lecturer.getId())).isEmpty();
    }

    private Semester saveConfiguredSemester() {
        var semester = ClassEnrollmentPolicyTest.configuredSemester();
        semester.setName("Class creation " + UUID.randomUUID().toString().substring(0, 8));
        return semesters.saveAndFlush(semester);
    }

    private User lecturer(UserStatus status) {
        return users.saveAndFlush(User.builder().email(UUID.randomUUID() + "@semester.example.test")
                .passwordHash("fixture").fullName("Test lecturer").role(Role.ROLE_LECTURER).status(status)
                .lecturerId("GV2603998").academicIssueYear(2026).academicUnitKey("faculty-information-systems").build());
    }

    private String payload(UUID semester, UUID lecturer, String code, String extra) {
        return """
                {"semesterId":"%s","lecturerId":"%s","code":"%s","name":"Class","room":"B1","maxStudents":2%s}
                """.formatted(semester, lecturer, code, extra);
    }
}
