package vn.edu.uit.edulens.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.Semester;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.entity.enums.SemesterStatus;
import vn.edu.uit.edulens.entity.enums.UserStatus;
import vn.edu.uit.edulens.entity.enums.VisibilityOverride;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.SemesterRepository;
import vn.edu.uit.edulens.repository.UserRepository;
import vn.edu.uit.edulens.security.CustomUserDetails;

import java.time.Clock;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"spring.jpa.hibernate.ddl-auto=validate", "app.demo.seed-enabled=false"})
@AutoConfigureMockMvc
class AdminAcademicWritesPostgresIT {
    private static final String CLASSES = "/api/v1/admin/classes";
    private static final String SEMESTERS = "/api/v1/admin/semesters";
    private static final String USERS = "/api/v1/admin/users";
    private final User admin = User.builder().id(UUID.randomUUID()).email("management@example.invalid")
            .role(Role.ROLE_ADMIN).passwordHash("unused").build();

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired CourseClassRepository classes;
    @Autowired SemesterRepository semesters;
    @Autowired AcademicCodeIssuer codes;
    @Autowired TransactionTemplate transactions;
    @MockBean Clock clock;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        AdminAcademicsAndExportPostgresIT.useDisposableDatabase(registry);
    }

    @BeforeEach
    void setClock() {
        when(clock.instant()).thenReturn(ClassEnrollmentPolicyTest.OPEN);
    }

    @Test
    @Transactional
    void restoringArchivedClassRequiresActiveReplacementAndRetainsPrivateEnrollment() throws Exception {
        var term = term();
        term.setStatus(SemesterStatus.ARCHIVED);
        semesters.saveAndFlush(term);
        var oldLecturer = account(Role.ROLE_LECTURER);
        var inactive = account(Role.ROLE_LECTURER);
        var replacement = account(Role.ROLE_LECTURER);
        inactive.setStatus(UserStatus.LOCKED);
        users.saveAndFlush(inactive);
        UUID classId = course(term, oldLecturer, ClassStatus.ARCHIVED).getId();

        asAdmin(put(USERS + "/{id}/archive", oldLecturer.getId())).andExpect(status().isOk());
        asAdmin(put(CLASSES + "/{id}/restore", classId)).andExpect(status().isConflict());
        asAdmin(body(put(CLASSES + "/{id}/restore", classId), "{\"lecturerId\":\"%s\"}".formatted(inactive.getId())))
                .andExpect(status().isBadRequest());
        asAdmin(body(put(CLASSES + "/{id}/restore", classId), "{\"lecturerId\":\"%s\"}".formatted(replacement.getId())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.lecturerId").value(replacement.getId().toString()))
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.visibilityOverride").value("FORCE_PRIVATE"));
        asAdmin(put(CLASSES + "/{id}/restore", classId)).andExpect(status().isOk());
        assertThat(actions("CLASS", classId)).containsExactly("RESTORE");
    }

    @Test
    @Transactional
    void classAndSemesterAuditRecordChangesOnceWithoutAnIdempotencyHeader() throws Exception {
        String name = "Audit " + UUID.randomUUID().toString().substring(0, 8);
        String semesterPayload = """
                {"name":"%s","startDate":"2026-12-08","endDate":"2026-12-31",
                 "enrollmentOpenAt":"2026-12-08T00:00:00Z","enrollmentCloseAt":"2026-12-31T08:00:00Z",
                 "autoArchiveAt":"2027-01-02T00:00:00Z"}
                """.formatted(name);
        UUID termId = responseId(asAdmin(body(post(SEMESTERS), semesterPayload)));
        asAdmin(body(put(SEMESTERS + "/{id}", termId), semesterPayload)).andExpect(status().isOk());
        asAdmin(body(put(SEMESTERS + "/{id}", termId), semesterPayload.replace(name, name + " renamed")))
                .andExpect(status().isOk());

        User lecturer = account(Role.ROLE_LECTURER);
        User student = account(Role.ROLE_STUDENT);
        String payload = upsert(termId, lecturer.getId());
        UUID classId = responseId(asAdmin(body(post(CLASSES), payload)));
        asAdmin(body(put(CLASSES + "/{id}", classId), payload)).andExpect(status().isOk());
        asAdmin(body(put(CLASSES + "/{id}", classId), payload.replace("Test name", "New name"))).andExpect(status().isOk());
        String memberBody = "{\"studentId\":\"%s\"}".formatted(student.getId());
        asAdmin(body(post(CLASSES + "/{id}/members", classId), memberBody)).andExpect(status().isOk());
        asAdmin(delete(CLASSES + "/{id}/members/{student}", classId, student.getId())).andExpect(status().isOk());
        asAdmin(put(CLASSES + "/{id}/archive", classId)).andExpect(status().isOk());
        asAdmin(put(CLASSES + "/{id}/archive", classId)).andExpect(status().isOk());
        asAdmin(put(CLASSES + "/{id}/restore", classId)).andExpect(status().isOk());
        asAdmin(delete(CLASSES + "/{id}", classId)).andExpect(status().isOk());
        asAdmin(post(SEMESTERS + "/{id}/archive", termId)).andExpect(status().isOk());
        asAdmin(post(SEMESTERS + "/{id}/archive", termId)).andExpect(status().isOk());
        asAdmin(delete(SEMESTERS + "/{id}", termId)).andExpect(status().isOk());

        assertThat(actions("CLASS", classId)).containsExactlyInAnyOrder(
                "CREATE", "UPDATE", "ARCHIVE", "RESTORE", "DELETE");
        assertThat(jdbc.queryForList("""
                SELECT action FROM admin_audit_events
                WHERE actor_id = ? AND resource_type = 'CLASS_MEMBER' AND target_id = ?
                """, String.class, admin.getId(), classId + "/" + student.getId()))
                .containsExactlyInAnyOrder("ADD_MEMBER", "REMOVE_MEMBER");
        assertThat(actions("SEMESTER", termId)).containsExactlyInAnyOrder("CREATE", "UPDATE", "ARCHIVE", "DELETE");
        assertThat(jdbc.queryForObject("""
                SELECT array_to_string(changed_fields, ',') FROM admin_audit_events
                WHERE actor_id = ? AND target_id = ? AND action = 'UPDATE'
                """, String.class, admin.getId(), classId.toString())).isEqualTo("name");
    }

    @ParameterizedTest
    @ValueSource(strings = {"create", "assign", "restore"})
    void classWriteWaitsForAndRejectsAConcurrentLecturerArchive(String operation) throws Exception {
        var fixture = transactions.execute(tx -> {
            var term = term();
            var current = account(Role.ROLE_LECTURER);
            var candidate = account(Role.ROLE_LECTURER);
            ClassStatus state = operation.equals("restore") ? ClassStatus.ARCHIVED : ClassStatus.ACTIVE;
            return new Fixture(term.getId(), course(term, current, state).getId(), current, candidate);
        });
        var request = switch (operation) {
            case "create" -> body(post(CLASSES), upsert(fixture.termId(), fixture.candidate().getId()));
            case "assign" -> body(put(CLASSES + "/{id}", fixture.courseId()), upsert(fixture.termId(), fixture.candidate().getId()));
            case "restore" -> body(put(CLASSES + "/{id}/restore", fixture.courseId()),
                    "{\"lecturerId\":\"%s\"}".formatted(fixture.candidate().getId()));
            default -> throw new AssertionError(operation);
        };
        assertThat(raceArchive(fixture.candidate().getId(), request.with(user(new CustomUserDetails(admin))))).isEqualTo(400);
        assertThat(classes.findById(fixture.courseId()).orElseThrow().getLecturer().getId()).isEqualTo(fixture.owner().getId());
    }

    @ParameterizedTest
    @ValueSource(strings = {"admin", "lecturer", "student"})
    void addingStudentWaitsForAndRejectsAConcurrentAccountArchive(String path) throws Exception {
        var fixture = transactions.execute(tx -> {
            var term = term();
            var lecturer = account(Role.ROLE_LECTURER);
            var student = account(Role.ROLE_STUDENT);
            var course = course(term, lecturer, ClassStatus.ACTIVE);
            return new Fixture(term.getId(), course.getId(), lecturer, student);
        });
        UUID id = fixture.courseId();
        User student = fixture.candidate();
        var request = switch (path) {
            case "admin" -> body(post(CLASSES + "/{id}/members", id),
                    "{\"studentId\":\"%s\"}".formatted(student.getId())).with(user(new CustomUserDetails(admin)));
            case "lecturer" -> body(post("/api/v1/classes/{id}/members", id),
                    "{\"studentCode\":\"%s\"}".formatted(student.getStudentId())).with(user(new CustomUserDetails(fixture.owner())));
            case "student" -> post("/api/v1/classes/{id}/enroll", id).with(user(new CustomUserDetails(student)));
            default -> throw new AssertionError(path);
        };
        int expected = switch (path) {
            case "admin" -> 400;
            case "lecturer" -> 404;
            default -> 403;
        };
        assertThat(raceArchive(student.getId(), request)).isEqualTo(expected);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM class_members WHERE class_id = ? AND student_id = ?",
                Integer.class, id, student.getId())).isZero();
    }

    private int raceArchive(UUID account, MockHttpServletRequestBuilder request) throws Exception {
        var ready = new CountDownLatch(1);
        var start = new CountDownLatch(1);
        try (var workers = Executors.newSingleThreadExecutor()) {
            var response = workers.submit(() -> {
                ready.countDown();
                assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                return mvc.perform(request).andReturn().getResponse().getStatus();
            });
            try {
                assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
                transactions.executeWithoutResult(tx -> {
                    try {
                        asAdmin(put(USERS + "/{id}/archive", account)).andExpect(status().isOk());
                        users.flush();
                        start.countDown();
                        assertThatThrownBy(() -> response.get(300, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
                    } catch (Exception ex) {
                        throw new AssertionError(ex);
                    }
                });
            } finally {
                start.countDown();
            }
            return response.get(10, TimeUnit.SECONDS);
        }
    }

    private List<String> actions(String resource, UUID target) {
        return jdbc.queryForList("SELECT action FROM admin_audit_events WHERE actor_id = ? AND resource_type = ? AND target_id = ?",
                String.class, admin.getId(), resource, target.toString());
    }

    private ResultActions asAdmin(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.with(user(new CustomUserDetails(admin))));
    }

    private UUID responseId(ResultActions result) throws Exception {
        var response = result.andExpect(status().isOk()).andReturn().getResponse();
        return UUID.fromString(json.readTree(response.getContentAsByteArray()).path("data").path("id").asText());
    }

    private static MockHttpServletRequestBuilder body(MockHttpServletRequestBuilder request, String content) {
        return request.contentType(MediaType.APPLICATION_JSON).content(content);
    }

    private static String upsert(UUID term, UUID lecturer) {
        return """
                {"semesterId":"%s","lecturerId":"%s","code":"MGMT","name":"Test name","maxStudents":10}
                """.formatted(term, lecturer);
    }

    private Semester term() {
        var term = ClassEnrollmentPolicyTest.configuredSemester();
        term.setName("Management " + UUID.randomUUID().toString().substring(0, 8));
        return semesters.saveAndFlush(term);
    }

    private User account(Role role) {
        var account = User.builder().email(UUID.randomUUID() + "@example.invalid").fullName("Management fixture")
                .role(role).passwordHash("unused").build();
        boolean student = role == Role.ROLE_STUDENT;
        codes.issue(account, student ? "major-information-systems" : "faculty-information-systems",
                ClassEnrollmentPolicyTest.OPEN);
        return users.saveAndFlush(account);
    }

    private CourseClass course(Semester term, User owner, ClassStatus state) {
        return classes.saveAndFlush(CourseClass.builder().name("Write test").semester(term.getName()).academicSemester(term)
                .code("WRITE").lecturer(owner).inviteCode(UUID.randomUUID().toString().substring(0, 12))
                .visibilityOverride(VisibilityOverride.FORCE_PUBLIC).status(state).build());
    }

    private record Fixture(UUID termId, UUID courseId, User owner, User candidate) {}
}
