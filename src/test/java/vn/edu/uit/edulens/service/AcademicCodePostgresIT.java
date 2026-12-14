package vn.edu.uit.edulens.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.uit.edulens.dto.request.SendOtpRequest;
import vn.edu.uit.edulens.dto.request.VerifyOtpRequest;
import vn.edu.uit.edulens.dto.response.admin.AdminUserDetailResponse;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.entity.enums.OtpPurpose;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.UserRepository;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"spring.jpa.hibernate.ddl-auto=validate", "app.demo.seed-enabled=false",
        "firebase.config-path=disabled-for-admin-postgres-tests.json"})
@AutoConfigureMockMvc
class AcademicCodePostgresIT {
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        AdminAcademicsAndExportPostgresIT.useDisposableDatabase(registry);
    }

    private static final String STUDENT = "ROLE_STUDENT";
    private static final String LECTURER = "ROLE_LECTURER";
    private static final String MAJOR = "major-information-systems";
    private static final String FACULTY = "faculty-information-systems";
    private static final String FIRST = "academic-1@example.test";
    private static final String SECOND = "academic-2@example.test";
    private Instant beforeMidnight;
    private int issueYear;
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;
    @Autowired AuthService auth;
    @Autowired ObjectMapper mapper;
    @Autowired UserRepository users;
    @Autowired UserService userService;
    @MockBean EmailService email;
    @MockBean Clock clock;
    @MockBean SimpMessagingTemplate messaging;
    final Map<String, String> inbox = new ConcurrentHashMap<>();

    @BeforeEach
    void reset() {
        jdbc.update("DELETE FROM pending_registrations WHERE email IN (?,?)", FIRST, SECOND);
        jdbc.update("DELETE FROM users WHERE email IN (?,?)", FIRST, SECOND);
        // Counters survive account removal. Reserve unused years for each test and each rerun.
        issueYear = jdbc.queryForObject("SELECT coalesce(max(issue_year), 2025) + 1 FROM academic_code_counters", Integer.class);
        beforeMidnight = LocalDateTime.of(issueYear, 12, 31, 23, 59).atZone(ScheduleService.SCHOOL_ZONE).toInstant();
        when(clock.instant()).thenReturn(beforeMidnight);
        doAnswer(call -> {
            inbox.put(call.getArgument(0), call.getArgument(1));
            return null;
        }).when(email).sendOtpEmail(anyString(), anyString(), eq(OtpPurpose.REGISTER));
    }

    @Test
    void publicCatalogIncludesApprovedFacultyAndVietnameseOrder() throws Exception {
        mvc.perform(get("/api/v1/auth/academic-units").param("role", STUDENT))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(23))
                .andExpect(jsonPath("$.data[0].name").value("An toàn thông tin"))
                .andExpect(jsonPath("$.data[2].facultyName").value("Công nghệ thông tin"))
                .andExpect(jsonPath("$.data[5].code").value("06"))
                .andExpect(jsonPath("$.data[5].key").value(MAJOR))
                .andExpect(jsonPath("$.data[19].name").value("Toán tin"))
                .andExpect(jsonPath("$.data[19].facultyName").value("Khoa học và Kỹ thuật thông tin"));
        mvc.perform(get("/api/v1/auth/academic-units").param("role", LECTURER))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(7))
                .andExpect(jsonPath("$.data[0].name").value("Bộ môn Toán - Lý"))
                .andExpect(jsonPath("$.data[2].key").value(FACULTY));
        mvc.perform(get("/api/v1/auth/academic-units").param("role", "ROLE_ADMIN"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/auth/academic-units").param("role", "invalid"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(ErrorCode.INVALID_INPUT.getCode()));
        mvc.perform(get("/api/v1/auth/academic-units"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(ErrorCode.INVALID_INPUT.getCode()));
    }

    @Test
    void concurrentVerificationOfOneOtpConsumesOneOrdinal() throws Exception {
        send(FIRST, STUDENT, MAJOR);
        assertThat(concurrent(() -> verifyResult(FIRST), () -> verifyResult(FIRST)))
                .containsExactlyInAnyOrder("ok", "REGISTRATION_DATA_NOT_FOUND");
        assertThat(users.findByEmail(FIRST).orElseThrow().getStudentId()).isEqualTo(code("SV", issueYear, "06000"));
    }

    @ParameterizedTest
    @CsvSource({
            "major-computer-science, Đại học chính quy",
            "major-computer-science-talented, Đại học tài năng",
            "major-computer-science-international, Đại học liên kết quốc tế",
            "major-information-technology-english, Đại học chính quy",
            "major-information-technology-vietnam-japan, Đại học chính quy"
    })
    void registrationAssignsEducationProgramFromSelectedUnit(String unit, String educationProgram) {
        send(FIRST, STUDENT, unit);
        assertThat(verifyResult(FIRST)).isEqualTo("ok");

        User user = users.findByEmail(FIRST).orElseThrow();
        assertThat(userService.getProfile(user.getId()).getEducationProgram()).isEqualTo(educationProgram);
        assertThat(AdminUserDetailResponse.from(user, 0, 0).educationProgram()).isEqualTo(educationProgram);
    }

    @Test
    void twoSuccessfulRegistrationsSerializeInTheSameGroup() throws Exception {
        send(FIRST, STUDENT, MAJOR);
        send(SECOND, STUDENT, MAJOR);
        assertThat(concurrent(() -> verifyResult(FIRST), () -> verifyResult(SECOND))).containsExactly("ok", "ok");
        assertThat(List.of(users.findByEmail(FIRST).orElseThrow().getStudentId(),
                users.findByEmail(SECOND).orElseThrow().getStudentId())).containsExactlyInAnyOrder(code("SV", issueYear, "06000"), code("SV", issueYear, "06001"));
    }

    @Test
    void resendWithinCooldownReturnsSameResponseRegardlessOfPassword() {
        send(FIRST, STUDENT, MAJOR);
        when(clock.instant()).thenReturn(beforeMidnight.plusSeconds(29));

        String cooldownMessage = "Bạn cần chờ trước khi yêu cầu gửi OTP mới";
        assertThatThrownBy(() -> send(FIRST, STUDENT, MAJOR))
                .isInstanceOf(AppException.class).hasMessage(cooldownMessage)
                .extracting("errorCode").isEqualTo(ErrorCode.OTP_RESEND_TOO_SOON);
        assertThatThrownBy(() -> send(FIRST, STUDENT, MAJOR, "changed-test-password"))
                .isInstanceOf(AppException.class).hasMessage(cooldownMessage)
                .extracting("errorCode").isEqualTo(ErrorCode.OTP_RESEND_TOO_SOON);
        verify(email, times(1)).sendOtpEmail(eq(FIRST), anyString(), eq(OtpPurpose.REGISTER));
        assertThat(verifyResult(FIRST)).isEqualTo("ok");
        assertThat(users.findByEmail(FIRST).orElseThrow().getStudentId()).isEqualTo(code("SV", issueYear, "06000"));
    }

    @Test
    void changedRegistrationWithinCooldownKeepsOriginalPayload() {
        send(FIRST, STUDENT, MAJOR);

        assertThatThrownBy(() -> send(FIRST, STUDENT, "major-applied-mathematics"))
                .isInstanceOf(AppException.class).extracting("errorCode").isEqualTo(ErrorCode.OTP_RESEND_TOO_SOON);
        assertThatThrownBy(() -> send(FIRST, LECTURER, FACULTY))
                .isInstanceOf(AppException.class).extracting("errorCode").isEqualTo(ErrorCode.OTP_RESEND_TOO_SOON);
        verify(email, times(1)).sendOtpEmail(eq(FIRST), anyString(), eq(OtpPurpose.REGISTER));
        assertThat(verifyResult(FIRST)).isEqualTo("ok");

        var user = users.findByEmail(FIRST).orElseThrow();
        assertThat(user.getRole()).isEqualTo(Role.ROLE_STUDENT);
        assertThat(user.getAcademicUnitKey()).isEqualTo(MAJOR);
        assertThat(user.getStudentId()).isEqualTo(code("SV", issueYear, "06000"));
    }

    @Test
    void changedRegistrationAfterCooldownRequiresNewOtpAndUsesYearWhenVerified() {
        when(clock.instant()).thenReturn(beforeMidnight.minusSeconds(30));
        send(FIRST, STUDENT, MAJOR);
        String originalOtp = inbox.get(FIRST);

        when(clock.instant()).thenReturn(beforeMidnight);
        send(FIRST, LECTURER, FACULTY);
        verify(email, times(2)).sendOtpEmail(eq(FIRST), anyString(), eq(OtpPurpose.REGISTER));
        assertThat(inbox.get(FIRST)).isNotEqualTo(originalOtp);

        when(clock.instant()).thenReturn(beforeMidnight.plusSeconds(120));
        assertThatThrownBy(() -> verifyOtp(FIRST, originalOtp))
                .isInstanceOf(AppException.class).extracting("errorCode").isEqualTo(ErrorCode.INVALID_OTP);
        assertThat(users.findByEmail(FIRST)).isEmpty();
        assertThat(verifyResult(FIRST)).isEqualTo("ok");

        var user = users.findByEmail(FIRST).orElseThrow();
        assertThat(user.getLecturerId()).isEqualTo(code("GV", issueYear + 1, "03000"));
        assertThat(user.getStudentId()).isNull();
        assertThat(user.getFaculty()).isEqualTo("Hệ thống thông tin");
        assertThat(user.getEducationProgram()).isNull();
    }

    @Test
    void wrongAndExpiredOtpPersistFailureWithoutIssuingCode() {
        send(FIRST, STUDENT, MAJOR);
        assertThatThrownBy(() -> verifyOtp(FIRST, "wrong")).isInstanceOf(AppException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.INVALID_OTP);
        assertThat(jdbc.queryForObject("SELECT failed_attempts FROM pending_registrations WHERE email=?", Integer.class, FIRST)).isOne();
        when(clock.instant()).thenReturn(beforeMidnight.plusSeconds(301));
        assertThat(verifyResult(FIRST)).isEqualTo("OTP_EXPIRED");
        assertThat(verifyResult(FIRST)).isEqualTo("REGISTRATION_DATA_NOT_FOUND");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM academic_code_counters WHERE issue_year=?", Integer.class, issueYear)).isZero();
    }

    @Test
    void fullGroupRejectsNextRegistrationButSeparateGroupStartsAtZero() {
        jdbc.update("INSERT INTO academic_code_counters(role,issue_year,unit_key,last_ordinal) VALUES (?,?,?,998)", STUDENT, issueYear, MAJOR);
        send(FIRST, STUDENT, MAJOR);
        assertThat(verifyResult(FIRST)).isEqualTo("ok");
        assertThat(users.findByEmail(FIRST).orElseThrow().getStudentId()).isEqualTo(code("SV", issueYear, "06999"));
        when(clock.instant()).thenReturn(beforeMidnight.minusSeconds(30));
        send(SECOND, STUDENT, MAJOR);
        assertThat(verifyResult(SECOND)).isEqualTo("ACADEMIC_CODE_EXHAUSTED");
        assertThat(users.findByEmail(SECOND)).isEmpty();
        when(clock.instant()).thenReturn(beforeMidnight);
        send(SECOND, LECTURER, FACULTY);
        assertThat(verifyResult(SECOND)).isEqualTo("ok");
        assertThat(users.findByEmail(SECOND).orElseThrow().getLecturerId()).isEqualTo(code("GV", issueYear, "03000"));
    }

    @Test
    void rollbackAfterVerificationPreservesPendingAndReturnsOrdinal() {
        send(FIRST, STUDENT, MAJOR);
        tx.executeWithoutResult(s -> {
            assertThat(verifyResult(FIRST)).isEqualTo("ok");
            s.setRollbackOnly();
        });
        assertThat(users.findByEmail(FIRST)).isEmpty();
        assertThat(verifyResult(FIRST)).isEqualTo("ok");
        assertThat(users.findByEmail(FIRST).orElseThrow().getStudentId()).isEqualTo(code("SV", issueYear, "06000"));
    }

    @Test
    void legacyPendingAndRoleMismatchRequireAValidNewSelection() {
        assertThatThrownBy(() -> send(FIRST, STUDENT, FACULTY))
                .isInstanceOf(AppException.class).extracting("errorCode").isEqualTo(ErrorCode.INVALID_INPUT);
        verifyNoInteractions(email);
        when(clock.instant()).thenReturn(beforeMidnight.minusSeconds(30));
        send(FIRST, STUDENT, MAJOR);
        jdbc.update("UPDATE pending_registrations SET academic_unit_key=NULL WHERE email=?", FIRST);
        assertThat(verifyResult(FIRST)).isEqualTo("INVALID_INPUT");
        when(clock.instant()).thenReturn(beforeMidnight);
        send(FIRST, STUDENT, MAJOR);
        assertThat(verifyResult(FIRST)).isEqualTo("ok");
        var user = users.findByEmail(FIRST).orElseThrow();
        assertThat(user.getAcademicUnitName()).isEqualTo("Hệ thống thông tin");
        assertThat(user.getAcademicIssueYear()).isEqualTo(issueYear);
        assertThat(user.getStudentId()).isEqualTo(code("SV", issueYear, "06000"));
    }

    @Test
    void failingUserInsertRollsBackCounterAndLeavesOtpUsable() {
        // Occupy the next identifier with a direct fixture to exercise a failure at commit time.
        users.saveAndFlush(User.builder().email(SECOND).passwordHash("hash").fullName("Fixture")
                .role(Role.ROLE_STUDENT).academicIssueYear(issueYear).academicUnitKey(MAJOR)
                .studentId(code("SV", issueYear, "06000")).build());
        send(FIRST, STUDENT, MAJOR);
        assertThatThrownBy(() -> verifyResult(FIRST)).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(users.findByEmail(FIRST)).isEmpty();
        jdbc.update("DELETE FROM users WHERE email=?", SECOND);
        assertThat(verifyResult(FIRST)).isEqualTo("ok");
        assertThat(users.findByEmail(FIRST).orElseThrow().getStudentId()).isEqualTo(code("SV", issueYear, "06000"));
    }

    @Test
    void deletingIssuedAccountDoesNotRecycleItsNumber() {
        send(FIRST, STUDENT, MAJOR);
        assertThat(verifyResult(FIRST)).isEqualTo("ok");
        jdbc.update("DELETE FROM users WHERE email=?", FIRST);
        send(SECOND, STUDENT, MAJOR);
        assertThat(verifyResult(SECOND)).isEqualTo("ok");
        assertThat(users.findByEmail(SECOND).orElseThrow().getStudentId()).isEqualTo(code("SV", issueYear, "06001"));
    }

    @Test
    void archivingUnitAfterOtpWasSentPreventsCodeIssue() {
        send(FIRST, STUDENT, MAJOR);

        tx.executeWithoutResult(transaction -> {
            jdbc.update("UPDATE academic_units SET archived_at = now() WHERE unit_key = ?", MAJOR);
            assertThat(verifyResult(FIRST)).isEqualTo("INVALID_INPUT");
            assertThat(users.findByEmail(FIRST)).isEmpty();
            assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM academic_code_counters WHERE issue_year = ? AND unit_key = ?
                    """, Integer.class, issueYear, MAJOR)).isZero();
            transaction.setRollbackOnly();
        });

        assertThat(verifyResult(FIRST)).isEqualTo("ok");
        assertThat(users.findByEmail(FIRST).orElseThrow().getStudentId()).isEqualTo(code("SV", issueYear, "06000"));
    }

    @Test
    void catalogEditsPreserveIssuedCodeFacultyAndEducationProgram() {
        send(FIRST, STUDENT, MAJOR);
        assertThat(verifyResult(FIRST)).isEqualTo("ok");

        tx.executeWithoutResult(transaction -> {
            jdbc.update("""
                    UPDATE academic_units SET name = 'Tên ngành mới', faculty_name = 'Khoa mới',
                                              education_program = 'Đại học tài năng'
                    WHERE unit_key = ?
                    """, MAJOR);
            User user = users.findByEmail(FIRST).orElseThrow();
            assertThat(user.getStudentId()).isEqualTo(code("SV", issueYear, "06000"));
            assertThat(user.getAcademicUnitName()).isEqualTo("Tên ngành mới");
            assertThat(user.getFaculty()).isEqualTo("Hệ thống thông tin");
            assertThat(user.getEducationProgram()).isEqualTo("Đại học chính quy");
            transaction.setRollbackOnly();
        });
    }

    private static String code(String prefix, int year, String suffix) {
        return String.format(Locale.ROOT, "%s%02d%s", prefix, year % 100, suffix);
    }

    private void send(String address, String role, String unit) {
        send(address, role, unit, "test-password");
    }

    private void send(String address, String role, String unit, String password) {
        auth.sendOtp(mapper.convertValue(Map.of("email", address, "purpose", "REGISTER",
                "fullName", "Nguyễn An", "password", password, "role", role,
                "academicUnitKey", unit), SendOtpRequest.class));
    }

    private void verifyOtp(String address, String otp) {
        auth.verifyOtp(VerifyOtpRequest.builder().email(address).otpCode(otp).purpose(OtpPurpose.REGISTER).build());
    }

    private String verifyResult(String address) {
        try {
            verifyOtp(address, inbox.get(address));
            return "ok";
        } catch (AppException ex) {
            return ex.getErrorCode().name();
        }
    }

    private static List<String> concurrent(Callable<String> first, Callable<String> second) throws Exception {
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var left = pool.submit(() -> { start.await(10, TimeUnit.SECONDS); return first.call(); });
            var right = pool.submit(() -> { start.await(10, TimeUnit.SECONDS); return second.call(); });
            return List.of(left.get(15, TimeUnit.SECONDS), right.get(15, TimeUnit.SECONDS));
        }
    }
}
