package vn.edu.uit.edulens.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.Semester;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.SemesterRepository;
import vn.edu.uit.edulens.repository.UserRepository;
import vn.edu.uit.edulens.security.CustomUserDetails;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.jpa.hibernate.ddl-auto=validate",
        "app.demo.seed-enabled=false",
        "app.lifecycle.scheduler-enabled=false"
})
@AutoConfigureMockMvc
@DirtiesContext
class AdminClassWriteRequestPostgresIT {
    private static final String HEADER = "Idempotency-Key";
    private static final String CANCEL = "/api/v1/admin/class-write-requests/{key}/cancel";
    private static final String CLASS = "/api/v1/admin/classes/{id}";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        AdminClassArchivePostgresIT.useDisposableDatabase(registry);
    }

    @Autowired private MockMvc mvc;
    @Autowired private CourseClassRepository classes;
    @Autowired private SemesterRepository semesters;
    @Autowired private UserRepository users;
    @Autowired private AcademicCodeIssuer codes;
    @Autowired private TransactionTemplate transactions;
    @Autowired private ClassWriteRequestService requests;
    @Autowired private org.springframework.jdbc.core.JdbcTemplate jdbc;

    private User admin;
    private Semester semester;
    private User lecturer;

    @BeforeEach
    void setUp() {
        admin = account(Role.ROLE_ADMIN);
        lecturer = account(Role.ROLE_LECTURER);
        semester = semesters.saveAndFlush(Semester.builder().name("Write test " + UUID.randomUUID().toString().substring(0, 8)).build());
    }

    @Test
    void cancellationFencesTheOriginalRequestButAllowsANewConfirmedWrite() throws Exception {
        UUID classId = course().getId();
        UUID cancelled = UUID.randomUUID();
        mvc.perform(put(CANCEL, cancelled).with(user(new CustomUserDetails(admin))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").value("CANCELLED"));
        mvc.perform(delete(CLASS, classId).header(HEADER, cancelled).with(user(new CustomUserDetails(admin))))
                .andExpect(status().isConflict());
        assertThat(classes.existsById(classId)).isTrue();

        mvc.perform(delete(CLASS, classId).header(HEADER, UUID.randomUUID()).with(user(new CustomUserDetails(admin))))
                .andExpect(status().isOk());
        assertThat(classes.existsById(classId)).isFalse();
    }

    @Test
    void committedRequestIsReportedAppliedAndCannotExecuteTwice() throws Exception {
        UUID applied = UUID.randomUUID();
        UUID first = course().getId();
        UUID second = course().getId();
        mvc.perform(delete(CLASS, first).header(HEADER, applied).with(user(new CustomUserDetails(admin))))
                .andExpect(status().isOk());
        mvc.perform(put(CANCEL, applied).with(user(new CustomUserDetails(admin))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").value("APPLIED"));
        mvc.perform(delete(CLASS, second).header(HEADER, applied).with(user(new CustomUserDetails(admin))))
                .andExpect(status().isConflict());

        assertThat(classes.existsById(first)).isFalse();
        assertThat(classes.existsById(second)).isTrue();
        assertThat(jdbc.queryForList("""
                SELECT target_id FROM admin_audit_events
                WHERE actor_id = ? AND resource_type = 'CLASS' AND action = 'DELETE'
                """, String.class, admin.getId())).containsExactly(first.toString());
    }

    @Test
    void failedWriteLeavesNoAppliedOutcomeAndKeysAreScopedToTheAdmin() throws Exception {
        UUID key = UUID.randomUUID();
        mvc.perform(delete(CLASS, UUID.randomUUID()).header(HEADER, key).with(user(new CustomUserDetails(admin))))
                .andExpect(status().isNotFound());
        mvc.perform(put(CANCEL, key).with(user(new CustomUserDetails(admin))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").value("CANCELLED"));

        UUID classId = course().getId();
        User otherAdmin = account(Role.ROLE_ADMIN);
        mvc.perform(put(CANCEL, key).with(user(new CustomUserDetails(lecturer))))
                .andExpect(status().isForbidden());
        mvc.perform(delete(CLASS, classId).header(HEADER, key).with(user(new CustomUserDetails(otherAdmin))))
                .andExpect(status().isOk());
        mvc.perform(put(CANCEL, key).with(user(new CustomUserDetails(otherAdmin))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").value("APPLIED"));
    }

    @Test
    void cancellationWaitsForAWriteAlreadyInProgress() throws Exception {
        UUID key = UUID.randomUUID();
        UUID classId = course().getId();
        var writeHoldsRequest = new CountDownLatch(1);
        var allowCommit = new CountDownLatch(1);
        var cancellationStarted = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var write = workers.submit(() -> requests.apply(admin.getId(), key, () -> {
                classes.deleteById(classId);
                writeHoldsRequest.countDown();
                try {
                    assertThat(allowCommit.await(10, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(error);
                }
                return true;
            }));
            try {
                assertThat(writeHoldsRequest.await(5, TimeUnit.SECONDS)).isTrue();
                var cancellation = workers.submit(() -> {
                    cancellationStarted.countDown();
                    return requests.cancelOrRead(admin.getId(), key);
                });
                assertThat(cancellationStarted.await(5, TimeUnit.SECONDS)).isTrue();
                allowCommit.countDown();
                assertThat(write.get(5, TimeUnit.SECONDS)).isTrue();
                assertThat(cancellation.get(5, TimeUnit.SECONDS)).isEqualTo(ClassWriteRequestService.Outcome.APPLIED);
            } finally {
                allowCommit.countDown();
            }
        }
        assertThat(classes.existsById(classId)).isFalse();
    }

    @Test
    void browserCanSendIdempotencyHeaderFromAnotherOrigin() throws Exception {
        mvc.perform(options(CLASS, UUID.randomUUID())
                        .header("Origin", "https://admin.example.test")
                        .header("Access-Control-Request-Method", "DELETE")
                        .header("Access-Control-Request-Headers", HEADER))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Headers", HEADER));
    }

    private CourseClass course() {
        String code = UUID.randomUUID().toString().substring(0, 8);
        return classes.saveAndFlush(CourseClass.builder()
                .code(code).name("Write test").semester(semester.getName()).academicSemester(semester)
                .lecturer(lecturer).inviteCode(code).build());
    }

    private User account(Role role) {
        return transactions.execute(status -> {
            User account = User.builder().email(UUID.randomUUID() + "@class-write.example.test")
                    .fullName("Admin class write test").passwordHash("fixture").role(role).build();
            if (role == Role.ROLE_LECTURER) {
                codes.issue(account, "faculty-information-systems", Instant.parse("2091-01-01T00:00:00Z"));
            }
            return users.saveAndFlush(account);
        });
    }
}
