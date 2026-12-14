package vn.edu.uit.edulens.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.uit.edulens.dto.request.SendOtpRequest;
import vn.edu.uit.edulens.dto.request.VerifyOtpRequest;
import vn.edu.uit.edulens.entity.PendingRegistration;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.OtpPurpose;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.repository.PendingRegistrationRepository;
import vn.edu.uit.edulens.repository.UserRepository;
import vn.edu.uit.edulens.security.CustomUserDetails;

import java.time.Clock;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"spring.jpa.hibernate.ddl-auto=validate", "app.demo.seed-enabled=false"})
@AutoConfigureMockMvc
class AdminUserProvisioningPostgresIT {
    private static final String URL = "/api/v1/admin/users";
    private static final String MAJOR = "major-information-systems";
    private static final String PASSWORD = " test password ";
    private final UUID actorId = UUID.randomUUID();

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired PendingRegistrationRepository pending;
    @Autowired TransactionTemplate transactions;
    @Autowired AuthService auth;
    @Autowired Clock clock;
    @MockBean EmailService email;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        AdminAcademicsAndExportPostgresIT.useDisposableDatabase(registry);
    }

    @ParameterizedTest
    @CsvSource({"ROLE_STUDENT,major-information-systems,studentId,SV", "ROLE_LECTURER,faculty-information-systems,lecturerId,GV"})
    @Transactional
    void accountCanLogInImmediatelyAndOnlyContainsSafeAuditMetadata(String role, String unit, String codeField,
                                                                      String prefix) throws Exception {
        String address = address();
        ObjectNode request = payload("  " + address.toUpperCase(Locale.ROOT) + "  ").put("role", role)
                .put("academicUnitKey", unit);
        JsonNode result = data(create(request).andExpect(status().isCreated()));
        assertThat(result.path("email").asText()).isEqualTo(address);
        assertThat(result.path("lifecycleStatus").asText()).isEqualTo("ACTIVE");
        assertThat(result.path(codeField).asText()).matches(prefix + "[0-9]{7}");
        assertThat(result.toString()).doesNotContain(PASSWORD, "passwordHash", "otpCode");
        assertThat(pending.findByEmail(address)).isEmpty();
        verifyNoInteractions(email);

        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.createObjectNode().put("identifier", address).put("password", PASSWORD).toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.user.role").value(role))
                .andExpect(jsonPath("$.data.accessToken").isNotEmpty());
        assertThat(jdbc.queryForList("""
                SELECT action FROM admin_audit_events WHERE actor_id = ? AND target_id = ? AND resource_type = 'USER'
                """, String.class, actorId, result.path("id").asText())).containsExactly("CREATE");
    }

    @Test
    @Transactional
    void rejectsUnauthorizedInvalidAndDuplicateRequests() throws Exception {
        ObjectNode valid = payload(address());
        mvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(valid.toString())).andExpect(status().isUnauthorized());
        mvc.perform(post(URL).with(user("lecturer").roles("LECTURER"))
                        .contentType(MediaType.APPLICATION_JSON).content(valid.toString())).andExpect(status().isForbidden());
        create(valid.deepCopy().put("role", "ROLE_ADMIN")).andExpect(status().isBadRequest());
        create(valid.deepCopy().put("email", "person@example.org")).andExpect(status().isBadRequest());
        create(valid.deepCopy().put("email", "a..b@gmail.com")).andExpect(status().isBadRequest());
        create(valid.deepCopy().put("fullName", " ")).andExpect(status().isBadRequest());
        create(valid.deepCopy().put("password", "ễ".repeat(25))).andExpect(status().isBadRequest());
        create(valid.deepCopy().put("academicUnitKey", "missing")).andExpect(status().isBadRequest());
        create(valid.deepCopy().put("status", "ACTIVE")).andExpect(status().isBadRequest());
    }

    @Test
    @Transactional
    void conflictsLeaveExistingAccountsAndPendingOtpIntact() throws Exception {
        ObjectNode valid = payload(address()).put("phone", "+84912345678");
        create(valid).andExpect(status().isCreated());
        create(valid).andExpect(status().isConflict());
        create(valid.deepCopy().put("email", address())).andExpect(status().isConflict());

        String pendingEmail = address();
        PendingRegistration existing = pending.saveAndFlush(PendingRegistration.builder()
                .email(pendingEmail).fullName("Pending fixture").passwordHash("fixture").role(Role.ROLE_STUDENT)
                .academicUnitKey(MAJOR).otpHash("hash").otpExpiresAt(clock.instant().plusSeconds(90)).build());
        create(payload(pendingEmail)).andExpect(status().isConflict());
        assertThat(pending.findByEmail(pendingEmail)).isPresent();
        existing.setOtpExpiresAt(clock.instant().minusSeconds(1));
        pending.saveAndFlush(existing);
        create(payload(pendingEmail)).andExpect(status().isCreated());
        assertThat(pending.findByEmail(pendingEmail)).isEmpty();
    }

    @Test
    @Transactional
    void archivedUnitCannotBeUsedForAdminAccount() throws Exception {
        jdbc.update("UPDATE academic_units SET archived_at = now() WHERE unit_key = ?", MAJOR);
        create(payload(address())).andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_audit_events WHERE actor_id = ?", Integer.class, actorId))
                .isZero();
    }

    @Test
    void adminAndVerificationSerializeOnTheExistingRegistrationEmail() throws Exception {
        String address = address();
        AtomicReference<String> otp = new AtomicReference<>();
        doAnswer(call -> { otp.set(call.getArgument(1)); return null; })
                .when(email).sendOtpEmail(eq(address), anyString(), eq(OtpPurpose.REGISTER));
        auth.sendOtp(SendOtpRequest.builder().email(address).fullName("OTP fixture").password("fixture-secret")
                .role(Role.ROLE_STUDENT).academicUnitKey(MAJOR).purpose(OtpPurpose.REGISTER).build());
        var begin = new CyclicBarrier(2);
        try (var tasks = Executors.newFixedThreadPool(2)) {
            var admin = tasks.submit(() -> {
                begin.await(10, TimeUnit.SECONDS);
                return create(payload(address)).andReturn().getResponse().getStatus();
            });
            var verify = tasks.submit(() -> {
                begin.await(10, TimeUnit.SECONDS);
                return auth.verifyOtp(VerifyOtpRequest.builder().email(address).otpCode(otp.get())
                        .purpose(OtpPurpose.REGISTER).build());
            });
            assertThat(admin.get(15, TimeUnit.SECONDS)).isEqualTo(409);
            assertThat(verify.get(15, TimeUnit.SECONDS)).isTrue();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE email = ?", Integer.class, address)).isOne();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_audit_events WHERE actor_id = ?", Integer.class, actorId))
                    .isZero();
        } finally {
            jdbc.update("DELETE FROM pending_registrations WHERE email = ?", address);
            jdbc.update("DELETE FROM users WHERE email = ?", address);
        }
    }

    @Test
    void databaseFailureAfterIssuingCodeRollsBackTheCounterAndAudit() {
        String requested = address();
        int year = clock.instant().atZone(ScheduleService.SCHOOL_ZONE).getYear();
        int next = jdbc.queryForObject("""
                SELECT coalesce(max(last_ordinal), -1) + 1 FROM academic_code_counters WHERE issue_year = ? AND unit_key = ?
                """, Integer.class, year, MAJOR);
        String occupied = String.format(Locale.ROOT, "SV%02d06%03d", year % 100, next);
        transactions.executeWithoutResult(transaction -> {
            users.saveAndFlush(User.builder().email(address()).fullName("Code fixture").passwordHash("fixture")
                    .role(Role.ROLE_STUDENT).academicIssueYear(year).academicUnitKey(MAJOR).studentId(occupied).build());
            try {
                create(payload(requested)).andExpect(status().isConflict());
            } catch (Exception ex) {
                throw new AssertionError(ex);
            }
            transaction.setRollbackOnly();
        });
        assertThat(users.findByEmail(requested)).isEmpty();
        assertThat(jdbc.queryForObject("""
                SELECT coalesce(max(last_ordinal), -1) + 1 FROM academic_code_counters WHERE issue_year = ? AND unit_key = ?
                """, Integer.class, year, MAJOR)).isEqualTo(next);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_audit_events WHERE actor_id = ?", Integer.class, actorId))
                .isZero();
    }

    private ObjectNode payload(String address) {
        return json.createObjectNode().put("email", address).put("fullName", "Người dùng thử")
                .put("password", PASSWORD).put("role", "ROLE_STUDENT").put("academicUnitKey", MAJOR);
    }

    private ResultActions create(ObjectNode payload) throws Exception {
        var admin = new CustomUserDetails(User.builder().id(actorId).email("actor@example.invalid")
                .role(Role.ROLE_ADMIN).passwordHash("unused").build());
        return mvc.perform(post(URL).with(user(admin)).contentType(MediaType.APPLICATION_JSON).content(payload.toString()));
    }

    private JsonNode data(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsByteArray()).path("data");
    }

    private static String address() {
        return "managed-" + UUID.randomUUID() + "@gmail.com";
    }
}
