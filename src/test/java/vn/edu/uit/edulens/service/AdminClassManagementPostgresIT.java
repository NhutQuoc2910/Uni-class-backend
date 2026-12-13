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
import vn.edu.uit.edulens.entity.ClassSchedule;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.ScheduleException;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.entity.enums.ScheduleExceptionType;
import vn.edu.uit.edulens.repository.ClassScheduleRepository;
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import vn.edu.uit.edulens.repository.ScheduleExceptionRepository;
import vn.edu.uit.edulens.entity.Semester;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.entity.enums.UserStatus;
import vn.edu.uit.edulens.entity.enums.VisibilityOverride;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.SemesterRepository;
import vn.edu.uit.edulens.repository.UserRepository;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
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
    @Autowired ClassScheduleRepository schedules;
    @Autowired ClassMemberRepository members;
    @Autowired AcademicCodeIssuer academicCodes;
    @Autowired ScheduleExceptionRepository exceptions;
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

    @Test
    void editLegacyClassAndDeleteOnlyAfterItIsEmpty() throws Exception {
        var semester = semesters.saveAndFlush(Semester.builder()
                .name("Legacy " + UUID.randomUUID()).build());
        var lecturer = lecturer(UserStatus.ACTIVE);
        var course = classes.saveAndFlush(CourseClass.builder()
                .code("LEGACY").name("Legacy class").academicSemester(semester).semester(semester.getName())
                .lecturer(lecturer).inviteCode("LGC-042").build());
        String url = "/api/v1/admin/classes/" + course.getId();
        String body = payload(semester.getId(), lecturer.getId(), "LEGACY", "");
        mvc.perform(put(url).with(user("lecturer").roles("LECTURER"))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        mvc.perform(put(url).with(user("admin").roles("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.room").value("B1"))
                .andExpect(jsonPath("$.data.effectiveVisibility").value("PRIVATE"));
        mvc.perform(delete(url).with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk());
        assertThat(classes.existsById(course.getId())).isFalse();
    }

    @Test
    void cannotTransferClassWhenItsWindowExceedsDestinationCutoff() throws Exception {
        var from = saveConfiguredSemester();
        var to = saveConfiguredSemester();
        to.setAutoArchiveAt(ClassEnrollmentPolicyTest.CLOSE);
        semesters.flush();
        var lecturer = lecturer(UserStatus.ACTIVE);
        var course = classes.saveAndFlush(CourseClass.builder()
                .code("MOVE").name("Move class").academicSemester(from).semester(from.getName())
                .lecturer(lecturer).inviteCode("MOV-042").build());
        String window = ",\"enrollmentOpenAt\":\"2026-12-08T01:00:00Z\",\"enrollmentCloseAt\":\"2026-12-08T03:00:00Z\"";
        mvc.perform(put("/api/v1/admin/classes/{id}", course.getId()).with(user("admin").roles("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload(to.getId(), lecturer.getId(), "MOVE", window)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(40000));
        assertThat(course.getAcademicSemester().getId()).isEqualTo(from.getId());
    }

    @Test
    void deletesArchivedClassWithWeeklyScheduleAndRelatedExceptions() throws Exception {
        var semester = saveConfiguredSemester();
        var lecturer = lecturer(UserStatus.ACTIVE);
        var course = classes.saveAndFlush(CourseClass.builder()
                .code("EMPTY").name("Archived class").academicSemester(semester).semester(semester.getName())
                .lecturer(lecturer).inviteCode("DEL-042").status(ClassStatus.ARCHIVED).build());
        var date = LocalDate.parse("2026-12-08");
        var schedule = schedules.saveAndFlush(ClassSchedule.builder().courseClass(course).dayOfWeek(2)
                .startDate(date).endDate(date.plusDays(7)).startTime(LocalTime.of(8, 0))
                .endTime(LocalTime.of(10, 0)).build());
        var cancelled = exceptions.saveAndFlush(ScheduleException.builder().courseClass(course)
                .classSchedule(schedule).exceptionType(ScheduleExceptionType.CANCELLED).originalDate(date).build());
        var related = exceptions.saveAndFlush(ScheduleException.builder().courseClass(course)
                .classSchedule(schedule).exceptionType(ScheduleExceptionType.MAKEUP)
                .relatedException(cancelled).occurrenceDate(date.plusDays(1)).build());

        mvc.perform(delete("/api/v1/admin/classes/{id}", course.getId()).with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk());
        classes.flush();
        assertThat(classes.existsById(course.getId())).isFalse();
        assertThat(schedules.existsById(schedule.getId())).isFalse();
        assertThat(exceptions.existsById(cancelled.getId())).isFalse();
        assertThat(exceptions.existsById(related.getId())).isFalse();
    }

    @Test
    void managesPrivateClassRosterAndRequiresExplicitCapacityOverride() throws Exception {
        var semester = saveConfiguredSemester();
        var lecturer = lecturer(UserStatus.ACTIVE);
        var classId = classes.saveAndFlush(CourseClass.builder().code("PRIVATE").name("Private class")
                .academicSemester(semester).semester(semester.getName()).lecturer(lecturer)
                .visibilityOverride(VisibilityOverride.FORCE_PRIVATE)
                .inviteCode("PRV-042").maxStudents(1).build()).getId();
        User first = student();
        User second = student();
        String url = "/api/v1/admin/classes/" + classId + "/members";
        String firstBody = "{\"studentId\":\"%s\"}".formatted(first.getId());
        String secondBody = "{\"studentId\":\"%s\"}".formatted(second.getId());
        var admin = user("admin").roles("ADMIN");

        mvc.perform(post(url).with(user("student").roles("STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON).content(firstBody))
                .andExpect(status().isForbidden());
        mvc.perform(post(url).with(admin).contentType(MediaType.APPLICATION_JSON).content(firstBody))
                .andExpect(status().isOk());
        mvc.perform(post(url).with(admin).contentType(MediaType.APPLICATION_JSON).content(firstBody))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(40008));
        mvc.perform(post(url).with(admin).contentType(MediaType.APPLICATION_JSON).content(secondBody))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(40904));
        mvc.perform(post(url).with(admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"studentId\":\"%s\",\"allowOverCapacity\":true}".formatted(second.getId())))
                .andExpect(status().isOk());
        assertThat(members.countByCourseClassId(classId)).isEqualTo(2);
        mvc.perform(delete(url + "/{studentId}", first.getId()).with(admin)).andExpect(status().isOk());
        mvc.perform(delete(url + "/{studentId}", first.getId()).with(admin))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value(40406));
        assertThat(members.countByCourseClassId(classId)).isEqualTo(1);
    }

    private User student() {
        var student = User.builder().email(UUID.randomUUID() + "@semester.example.test")
                .passwordHash("fixture").fullName("Test student").role(Role.ROLE_STUDENT).build();
        academicCodes.issue(student, "major-information-systems", ClassEnrollmentPolicyTest.OPEN);
        return users.saveAndFlush(student);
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
