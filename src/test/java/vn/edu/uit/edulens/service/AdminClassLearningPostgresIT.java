package vn.edu.uit.edulens.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.entity.Assignment;
import vn.edu.uit.edulens.entity.ClassMember;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.ScheduleException;
import vn.edu.uit.edulens.entity.Submission;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.entity.enums.ScheduleExceptionStatus;
import vn.edu.uit.edulens.entity.enums.ScheduleExceptionType;
import vn.edu.uit.edulens.repository.AssignmentRepository;
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.ScheduleExceptionRepository;
import vn.edu.uit.edulens.repository.SemesterRepository;
import vn.edu.uit.edulens.repository.SubmissionRepository;
import vn.edu.uit.edulens.repository.UserRepository;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.edu.uit.edulens.AdminPrincipalFixture.adminPrincipal;
import static vn.edu.uit.edulens.entity.enums.ScheduleExceptionStatus.*;
import static vn.edu.uit.edulens.entity.enums.ScheduleExceptionType.*;

@SpringBootTest(properties = {"spring.jpa.hibernate.ddl-auto=validate", "app.demo.seed-enabled=false"})
@AutoConfigureMockMvc
@Transactional
class AdminClassLearningPostgresIT {
    private static final String CLASS = "/api/v1/admin/classes/{id}/";
    private static final String SCHEDULES = "schedule-exceptions";
    private static final String GRADES = "published-grades";
    private static final LocalDate DAY = LocalDate.of(2026, 12, 10);
    private static final Instant SUBMITTED = Instant.parse("2026-12-09T10:00:00Z");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        AdminAcademicsAndExportPostgresIT.useDisposableDatabase(registry);
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired CourseClassRepository classes;
    @Autowired SemesterRepository semesters;
    @Autowired AssignmentRepository assignments;
    @Autowired ClassMemberRepository members;
    @Autowired SubmissionRepository submissions;
    @Autowired ScheduleExceptionRepository exceptions;

    private CourseClass archived;
    private CourseClass other;

    @BeforeEach
    void seedClasses() {
        var lecturer = account(Role.ROLE_LECTURER, "Giảng viên", null);
        archived = course("LEARN1", lecturer, ClassStatus.ARCHIVED);
        other = course("LEARN2", lecturer, ClassStatus.ACTIVE);
    }

    @Test
    void readsOnlyPublishedExceptionsFromArchivedClassWithStablePages() throws Exception {
        var cancelled = exception(archived, DAY, CANCELLED, PUBLISHED);
        var makeup = exception(archived, DAY, MAKEUP, PUBLISHED);
        exception(archived, DAY.plusDays(1), MODIFIED, PUBLISHED);
        exception(archived, DAY, CANCELLED, DRAFT);
        exception(archived, DAY, MAKEUP, REVOKED);
        exception(other, DAY, MODIFIED, PUBLISHED);

        var firstDay = List.of(cancelled.toString(), makeup.toString()).stream().sorted().toList();
        mvc.perform(read(SCHEDULES).param("size", "2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalElements").value(3))
                .andExpect(jsonPath("$.data.items[*].id", contains(firstDay.get(0), firstDay.get(1))))
                .andExpect(jsonPath("$.data.items[*].status", contains("PUBLISHED", "PUBLISHED")))
                .andExpect(jsonPath("$.data.items[*].exceptionType", containsInAnyOrder("CANCELLED", "MAKEUP")))
                .andExpect(jsonPath("$.data.items[0].originalDate").value("2026-12-10"));
        mvc.perform(read(SCHEDULES).param("size", "2").param("page", "1")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[*].exceptionType", contains("MODIFIED")))
                .andExpect(jsonPath("$.data.items[0].occurrenceDate").value("2026-12-13"))
                .andExpect(jsonPath("$.data.items[0].room").value("B3.14"))
                .andExpect(jsonPath("$.data.items[0].reason").value("Lịch đã công bố"));
    }

    @Test
    void readsPublishedFileAndDirectGradesEvenAfterLeavingClassAndIgnoresDrafts() throws Exception {
        var pastStudent = account(Role.ROLE_STUDENT, "Nguyễn An", "SV2606111");
        var directStudent = account(Role.ROLE_STUDENT, "Trần Bình", "SV2606222");
        var ungraded = account(Role.ROLE_STUDENT, "Lê Uyên", "SV2606333");
        var lab = assignment(archived, "Lab 1");
        var secondLab = assignment(archived, "Lab 2");
        var pastMembership = members.saveAndFlush(ClassMember.builder().courseClass(archived).student(pastStudent).build());
        members.saveAndFlush(ClassMember.builder().courseClass(archived).student(directStudent).build());
        submission(lab, pastStudent, "/api/v1/storage/files/submissions/fixture.pdf", 8.5, "Điểm đã công bố");
        submission(lab, directStudent, "graded-by-lecturer", 0.0, "Chấm trực tiếp");
        submission(lab, ungraded, "/api/v1/storage/files/submissions/ungraded.pdf", null, null);
        submission(secondLab, pastStudent, "graded-by-lecturer", 7.0, null);
        submission(assignment(other, "Lớp khác"), pastStudent, "graded-by-lecturer", 10.0, null);
        draft(lab, pastStudent);
        draft(lab, ungraded);
        members.deleteById(pastMembership.getId());
        members.flush();

        mvc.perform(read(GRADES)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(3))
                .andExpect(jsonPath("$.data.items[*].score", containsInAnyOrder(8.5, 0.0, 7.0)))
                .andExpect(jsonPath("$.data.items[*].assignmentTitle", containsInAnyOrder("Lab 1", "Lab 1", "Lab 2")))
                .andExpect(jsonPath("$.data.items[*].studentId", containsInAnyOrder(
                        pastStudent.getId().toString(), pastStudent.getId().toString(), directStudent.getId().toString())));
        mvc.perform(read(GRADES).param("q", "  SV2606111  ")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(2))
                .andExpect(jsonPath("$.data.items[*].studentCode", contains("SV2606111", "SV2606111")))
                .andExpect(jsonPath("$.data.items[*].submittedAt", contains(SUBMITTED.toString(), SUBMITTED.toString())))
                .andExpect(jsonPath("$.data.items[0].fileUrl").doesNotExist());
        mvc.perform(read(GRADES).param("q", "nGuyễn AN")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[*].feedback", containsInAnyOrder("Điểm đã công bố", null)));
        mvc.perform(read(GRADES).param("q", "nGuyễn AN").param("studentId", directStudent.getId().toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items").isEmpty());
        mvc.perform(read(GRADES).param("studentId", directStudent.getId().toString()).param("q", "260622"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].feedback").value("Chấm trực tiếp"));
        mvc.perform(read(GRADES).param("q", "%_")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty());

        var expected = List.of(
                lab.getId() + "/" + pastStudent.getId(),
                lab.getId() + "/" + directStudent.getId(),
                secondLab.getId() + "/" + pastStudent.getId()).stream().sorted().toList();
        for (int page = 0; page < expected.size(); page++) {
            var ids = expected.get(page).split("/");
            mvc.perform(read(GRADES).param("size", "1").param("page", Integer.toString(page)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].assignmentId").value(ids[0]))
                    .andExpect(jsonPath("$.data.items[0].studentId").value(ids[1]));
        }
    }

    @Test
    void enforcesAdminClassAndPageBoundaries() throws Exception {
        for (var path : List.of(SCHEDULES, GRADES)) {
            mvc.perform(get(CLASS + path, archived.getId())).andExpect(status().isUnauthorized());
            mvc.perform(get(CLASS + path, archived.getId()).with(user("student").roles("STUDENT")))
                    .andExpect(status().isForbidden());
            mvc.perform(get(CLASS + path, archived.getId()).with(user("lecturer").roles("LECTURER")))
                    .andExpect(status().isForbidden());
            mvc.perform(get(CLASS + path, UUID.randomUUID()).with(adminPrincipal())).andExpect(status().isNotFound());
            mvc.perform(read(path).param("size", "101")).andExpect(status().isBadRequest());
        }
        mvc.perform(read(GRADES).param("studentId", "invalid")).andExpect(status().isBadRequest());
    }

    private MockHttpServletRequestBuilder read(String path) {
        return get(CLASS + path, archived.getId()).with(adminPrincipal());
    }

    private User account(Role role, String name, String code) {
        return users.saveAndFlush(User.builder().role(role).fullName(name).studentId(code)
                .academicIssueYear(2026)
                .academicUnitKey(role == Role.ROLE_STUDENT ? "major-information-systems" : "faculty-information-systems")
                .lecturerId(role == Role.ROLE_LECTURER ? "GV2603555" : null)
                .email(UUID.randomUUID() + "@example.test").passwordHash("fixture").build());
    }

    private CourseClass course(String code, User lecturer, ClassStatus status) {
        var semester = SemesterTestFixtures.ensure(semesters, "Learning fixture");
        return classes.saveAndFlush(CourseClass.builder().code(code).name(code).lecturer(lecturer)
                .academicSemester(semester).semester(semester.getName()).inviteCode(code).status(status).build());
    }

    private UUID exception(CourseClass course, LocalDate date, ScheduleExceptionType type, ScheduleExceptionStatus status) {
        return exceptions.saveAndFlush(ScheduleException.builder().courseClass(course).originalDate(date)
                .occurrenceDate(type == CANCELLED ? null : date.plusDays(2)).exceptionType(type).status(status)
                .startTime(type == CANCELLED ? null : LocalTime.of(8, 30))
                .endTime(type == CANCELLED ? null : LocalTime.of(10, 30)).room("B3.14")
                .reason("Lịch đã công bố").build()).getId();
    }

    private Assignment assignment(CourseClass course, String title) {
        return assignments.saveAndFlush(Assignment.builder().courseClass(course).title(title).deadline(SUBMITTED.plusSeconds(86400)).build());
    }

    private void submission(Assignment assignment, User student, String file, Double score, String feedback) {
        submissions.saveAndFlush(Submission.builder().assignment(assignment).student(student)
                .fileUrl(file).submittedAt(SUBMITTED).score(score).feedback(feedback).build());
    }

    private void draft(Assignment assignment, User student) {
        jdbc.update("insert into grade_drafts (assignment_id, student_id, score, feedback) values (?, ?, ?, ?)",
                assignment.getId(), student.getId(), 9.0, "Nháp");
    }
}
