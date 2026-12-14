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

import static vn.edu.uit.edulens.AdminPrincipalFixture.adminPrincipal;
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
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Autowired vn.edu.uit.edulens.security.JwtTokenProvider tokens;
    @Autowired FileAccessService files;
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
        mvc.perform(post("/api/v1/admin/classes").with(adminPrincipal())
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
        mvc.perform(post("/api/v1/admin/classes").with(adminPrincipal())
                        .contentType(MediaType.APPLICATION_JSON).content(input))
                .andExpect(status().isBadRequest());
        lecturer.setStatus(UserStatus.ACTIVE);
        users.flush();
        mvc.perform(post("/api/v1/admin/classes").with(adminPrincipal())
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
        mvc.perform(put(url).with(adminPrincipal())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.room").value("B1"))
                .andExpect(jsonPath("$.data.effectiveVisibility").value("PRIVATE"));
        mvc.perform(delete(url).with(adminPrincipal()))
                .andExpect(status().isOk());
        assertThat(classes.existsById(course.getId())).isFalse();
    }

    @Test
    void deletesLecturerAndKeepsClassAvailableForReassignment() throws Exception {
        var semester = saveConfiguredSemester();
        var lecturer = lecturer(UserStatus.ACTIVE);
        var course = classes.saveAndFlush(CourseClass.builder().code("REASSIGN").name("Keep this class")
                .academicSemester(semester).semester(semester.getName()).lecturer(lecturer)
                .inviteCode("KEEP-042").build());
        String url = "/api/v1/admin/classes/" + course.getId();
        String token = tokens.generateToken(lecturer);
        var enrolled = student();
        jdbc.update("insert into class_members (id, class_id, student_id, joined_at) values (?, ?, ?, now())",
                UUID.randomUUID(), course.getId(), enrolled.getId());
        var storedKey = "materials/" + UUID.randomUUID() + ".pdf";
        jdbc.update("""
                insert into stored_files (storage_key, uploaded_by, content_type, size_bytes, created_at, first_attached_at)
                values (?, ?, ?, ?, now(), now())
                """,
                storedKey, lecturer.getId(), "application/pdf", 10);
        jdbc.update("""
                insert into materials (id, class_id, title, file_url, file_type, created_at)
                values (?, ?, 'Handout', ?, 'PDF', now())
                """, UUID.randomUUID(), course.getId(), "/api/v1/storage/files/" + storedKey);
        mvc.perform(delete("/api/v1/admin/users/{id}", lecturer.getId()).with(adminPrincipal()))
                .andExpect(status().isOk());
        classes.flush();
        assertThat(jdbc.queryForObject("select lecturer_id from classes where id = ?", UUID.class, course.getId())).isNull();
        mvc.perform(get(url).with(adminPrincipal())).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lecturerName").value("Chưa phân công"));
        mvc.perform(get("/api/v1/admin/users/{id}", lecturer.getId()).with(adminPrincipal()))
                .andExpect(status().isNotFound());
        var studentPrincipal = new vn.edu.uit.edulens.security.CustomUserDetails(enrolled);
        mvc.perform(get("/api/v1/classes/{id}", course.getId()).with(user(studentPrincipal)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.lecturerName").value("Chưa phân công"));
        mvc.perform(get("/api/v1/home/summary").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("select uploaded_by from stored_files where storage_key = ?", UUID.class, storedKey)).isNull();
        assertThat(files.requireDownload("materials", storedKey.substring("materials/".length()), studentPrincipal)).isNotNull();
        assertThat(members.countByCourseClassId(course.getId())).isEqualTo(1);
        var replacement = lecturer(UserStatus.ACTIVE);
        mvc.perform(put(url).with(adminPrincipal()).contentType(MediaType.APPLICATION_JSON)
                        .content(payload(semester.getId(), replacement.getId(), "REASSIGN", "")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lecturerId").value(replacement.getId().toString()));
    }

    @Test
    void deletesClassWithMembersAndAcademicContent() throws Exception {
        var semester = saveConfiguredSemester();
        var lecturer = lecturer(UserStatus.ACTIVE);
        var course = classes.saveAndFlush(CourseClass.builder().code("DELETE").name("Delete this class")
                .academicSemester(semester).semester(semester.getName()).lecturer(lecturer)
                .inviteCode("DEL-133").build());
        var student = student();
        jdbc.update("insert into class_members (id, class_id, student_id, joined_at) values (?, ?, ?, now())",
                UUID.randomUUID(), course.getId(), student.getId());
        var announcement = UUID.randomUUID();
        var otherContent = UUID.randomUUID();
        jdbc.update("insert into materials (id, class_id, title, file_url, file_type, created_at) values (?, ?, ?, ?, ?, now())",
                announcement, course.getId(), "News", "Message", "ANNOUNCEMENT");
        jdbc.update("insert into materials (id, class_id, title, file_url, file_type, created_at) values (?, ?, ?, ?, ?, now())",
                otherContent, course.getId(), "Urgent", "Message", "URGENT_ANNOUNCEMENT");
        jdbc.update("""
                insert into notification_intent (id, recipient, class_id, title, body, category, legacy_id, created_at, queue_email)
                values (?, ?, ?, 'Message', '', 'GENERAL', ?, now(), false)
                """, UUID.randomUUID(), student.getEmail(), course.getId(), "mat-" + announcement);
        var assignmentId = UUID.randomUUID();
        var submissionId = UUID.randomUUID();
        var sessionId = UUID.randomUUID();
        jdbc.update("insert into assignments (id, class_id, title, deadline, created_at) values (?, ?, 'Assignment', now(), now())",
                assignmentId, course.getId());
        jdbc.update("""
                insert into submissions (id, assignment_id, student_id, score, file_url, submitted_at)
                values (?, ?, ?, 9, 'graded-by-lecturer', now())
                """,
                submissionId, assignmentId, student.getId());
        jdbc.update("""
                insert into attendance_sessions (id, class_id, status, occurrence_key, scheduled_end_at, created_at)
                values (?, ?, 'OPEN', ?, now() + interval '30 minutes', now())
                """, sessionId, course.getId(), "fixture/" + sessionId);
        jdbc.update("""
                insert into attendance_records (id, session_id, student_id, status, scanned_at)
                values (?, ?, ?, 'PRESENT', now())
                """, UUID.randomUUID(), sessionId, student.getId());
        mvc.perform(delete("/api/v1/admin/academics/assignments/{id}", assignmentId).with(user("student").roles("STUDENT")))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/v1/admin/academics/assignments/{id}", assignmentId).with(adminPrincipal()))
                .andExpect(status().isOk());
        classes.flush();
        assertThat(jdbc.queryForObject("select count(*) from submissions where id = ?", Integer.class, submissionId)).isZero();
        mvc.perform(delete("/api/v1/admin/academics/materials/{id}", announcement).with(adminPrincipal()))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select count(*) from notification_intent where legacy_id = ?", Integer.class,
                "mat-" + announcement)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from materials where id = ?", Integer.class, otherContent)).isEqualTo(1);
        mvc.perform(delete("/api/v1/admin/classes/{id}", course.getId()).with(adminPrincipal()))
                .andExpect(status().isOk());
        classes.flush();
        assertThat(jdbc.queryForObject("select count(*) from class_members where class_id = ?", Integer.class, course.getId())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from attendance_records where session_id = ?", Integer.class, sessionId)).isZero();
        assertThat(users.existsById(student.getId())).isTrue();
    }

    @Test
    void deletesStudentDataFromTheRosterWithoutDeletingOtherStudents() throws Exception {
        var semester = saveConfiguredSemester();
        var lecturer = lecturer(UserStatus.ACTIVE);
        var course = classes.saveAndFlush(CourseClass.builder().code("ROSTER").name("Keep the roster")
                .academicSemester(semester).semester(semester.getName()).lecturer(lecturer)
                .inviteCode("KEEP-133").build());
        var removed = student();
        var kept = student();
        UUID assignment = UUID.randomUUID();
        jdbc.update("insert into assignments (id, class_id, title, deadline, created_at) values (?, ?, 'Assignment', now(), now())",
                assignment, course.getId());
        for (var student : java.util.List.of(removed, kept)) {
            jdbc.update("insert into class_members (id, class_id, student_id, joined_at) values (?, ?, ?, now())",
                    UUID.randomUUID(), course.getId(), student.getId());
            jdbc.update("""
                    insert into submissions (id, assignment_id, student_id, score, file_url, submitted_at)
                    values (?, ?, ?, 8, 'graded-by-lecturer', now())
                    """,
                    UUID.randomUUID(), assignment, student.getId());
        }
        var admin = adminPrincipal();
        mvc.perform(delete("/api/v1/admin/users/{id}", removed.getId()).with(admin)).andExpect(status().isOk());
        mvc.perform(delete("/api/v1/admin/users/{id}", removed.getId()).with(admin)).andExpect(status().isNotFound());
        users.flush();
        assertThat(jdbc.queryForList("select student_id from submissions where assignment_id = ?", UUID.class, assignment))
                .containsExactly(kept.getId());
        assertThat(jdbc.queryForList("select student_id from class_members where class_id = ?", UUID.class, course.getId()))
                .containsExactly(kept.getId());
        assertThat(jdbc.queryForObject("""
                select count(*) from admin_audit_events where resource_type = 'USER' and action = 'DELETE' and target_id = ?
                """, Integer.class, removed.getId().toString())).isEqualTo(1);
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
        mvc.perform(put("/api/v1/admin/classes/{id}", course.getId()).with(adminPrincipal())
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

        mvc.perform(delete("/api/v1/admin/classes/{id}", course.getId()).with(adminPrincipal()))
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
        var admin = adminPrincipal();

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
