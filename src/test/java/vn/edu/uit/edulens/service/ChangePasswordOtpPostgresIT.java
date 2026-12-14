package vn.edu.uit.edulens.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.OtpPurpose;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.repository.UserRepository;
import vn.edu.uit.edulens.security.CustomUserDetails;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.flyway.enabled=false",
        "spring.mail.username=mailer@example.test",
        "app.demo.seed-enabled=false"
})
@AutoConfigureMockMvc
class ChangePasswordOtpPostgresIT {
    private static final String OLD_PASSWORD = UUID.randomUUID().toString();
    private static final String NEW_PASSWORD = UUID.randomUUID().toString();
    private static final Instant START = Instant.parse("2026-12-14T04:00:00Z");
    private static final Pattern SIX_DIGITS = Pattern.compile("(?<![0-9])[0-9]{6}(?![0-9])");

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private UserRepository users;
    @Autowired private PasswordEncoder passwords;
    @MockBean private Clock clock;
    @MockBean private JavaMailSender mail;
    private final AtomicReference<Instant> now = new AtomicReference<>(START);
    private final LinkedBlockingQueue<MimeMessage> messages = new LinkedBlockingQueue<>();
    private User account;

    @DynamicPropertySource
    static void useDisposableDatabase(DynamicPropertyRegistry registry) {
        String url = System.getenv("ADMIN_TEST_DB_URL");
        if (url == null || !url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/uniclass_admin_test")) {
            throw new IllegalStateException("Use the disposable localhost database uniclass_admin_test");
        }
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", () -> System.getenv("ADMIN_TEST_DB_USERNAME"));
        registry.add("spring.datasource.password", () -> System.getenv("ADMIN_TEST_DB_PASSWORD"));
        registry.add("app.lifecycle.scheduler-enabled", () -> false);
    }

    @BeforeEach
    void setUp() {
        when(clock.instant()).thenAnswer(answer -> now.get());
        when(mail.createMimeMessage()).thenAnswer(answer ->
                new MimeMessage(Session.getInstance(new Properties())));
        doAnswer(answer -> {
            messages.add(answer.getArgument(0));
            return null;
        }).when(mail).send(any(MimeMessage.class));
        account = createAccount();
    }

    @Test
    void bothEndpointsRequireAnAuthenticatedAccountAndPutRequiresSixDigits() throws Exception {
        mvc.perform(post("/api/v1/users/me/password/otp").contentType(APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("currentPassword", OLD_PASSWORD))))
                .andExpect(status().isUnauthorized());
        mvc.perform(put("/api/v1/users/me/password").contentType(APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
        for (String invalid : new String[] {null, "12345", "1234567", "１２３４５６", " 123456 "}) {
            var body = mapper.createObjectNode()
                    .put("currentPassword", OLD_PASSWORD)
                    .put("newPassword", NEW_PASSWORD);
            if (invalid != null) {
                body.put("otpCode", invalid);
            }
            mvc.perform(put("/api/v1/users/me/password").with(user(new CustomUserDetails(account)))
                            .contentType(APPLICATION_JSON).content(mapper.writeValueAsString(body)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value(40000));
        }
        assertThat(passwords.matches(OLD_PASSWORD, reload().getPasswordHash())).isTrue();
    }

    @Test
    void codeBelongsToTheAuthenticatedAccountAndIsConsumedByTheChange() throws Exception {
        var issued = request(account, OLD_PASSWORD).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.expiresInSeconds").value(300))
                .andExpect(jsonPath("$.data.resendAfterSeconds").value(60))
                .andReturn();
        var masked = mapper.readTree(issued.getResponse().getContentAsString()).path("data").path("maskedEmail").asText();
        assertThat(masked).contains("***", "@example.test").doesNotContain(account.getEmail());

        String otp = receiveOtp(account);
        assertThat(reload().getOtpCode()).hasSize(64).isNotEqualTo(otp);
        confirm(createAccount(), OLD_PASSWORD, NEW_PASSWORD, otp).andExpect(jsonPath("$.code").value(40005));
        confirm(account, OLD_PASSWORD, NEW_PASSWORD, otp).andExpect(status().isOk());
        assertThat(passwords.matches(NEW_PASSWORD, reload().getPasswordHash())).isTrue();
        assertThat(reload().getOtpCode()).isNull();
        confirm(account, NEW_PASSWORD, UUID.randomUUID().toString(), otp).andExpect(jsonPath("$.code").value(40005));
    }

    @Test
    void resendReplacesThePreviousCodeAndExpiryIsExclusive() throws Exception {
        request(account, OLD_PASSWORD).andExpect(status().isOk());
        String previous = receiveOtp(account);
        now.set(START.plusSeconds(59));
        request(account, OLD_PASSWORD).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value(40020));
        now.set(START.plusSeconds(60));
        request(account, OLD_PASSWORD).andExpect(status().isOk());
        String current = receiveOtp(account);
        assertThat(current).isNotEqualTo(previous);
        confirm(account, OLD_PASSWORD, NEW_PASSWORD, previous).andExpect(jsonPath("$.code").value(40003));

        now.set(START.plusSeconds(360));
        confirm(account, OLD_PASSWORD, NEW_PASSWORD, current).andExpect(jsonPath("$.code").value(40004));
        assertThat(reload().getOtpCode()).isNull();
        assertThat(reload().getOtpFailedAttempts()).isZero();
    }

    @Test
    void wrongPasswordDoesNotSendOrConsumeOtpAndTheFifthWrongCodeInvalidatesIt() throws Exception {
        String wrongPassword = UUID.randomUUID().toString();
        request(account, wrongPassword).andExpect(jsonPath("$.code").value(40006));
        assertThat(messages).isEmpty();
        request(account, OLD_PASSWORD).andExpect(status().isOk());
        String otp = receiveOtp(account);
        confirm(account, wrongPassword, NEW_PASSWORD, otp).andExpect(jsonPath("$.code").value(40006));
        assertThat(reload().getOtpFailedAttempts()).isZero();
        confirm(account, OLD_PASSWORD, OLD_PASSWORD, otp).andExpect(jsonPath("$.code").value(40007));

        String wrong = otp.equals("000000") ? "111111" : "000000";
        for (int count = 1; count <= 4; count++) {
            confirm(account, OLD_PASSWORD, NEW_PASSWORD, wrong).andExpect(jsonPath("$.code").value(40003));
            assertThat(reload().getOtpFailedAttempts()).isEqualTo(count);
        }
        confirm(account, OLD_PASSWORD, NEW_PASSWORD, wrong).andExpect(jsonPath("$.code").value(40019));
        assertThat(reload().getOtpCode()).isNull();
        confirm(account, OLD_PASSWORD, NEW_PASSWORD, otp).andExpect(jsonPath("$.code").value(40005));
    }

    @Test
    void forgotAndChangePasswordCodesCannotBeUsedAcrossPurposes() throws Exception {
        mvc.perform(post("/api/v1/auth/forgot-password").contentType(APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("email", account.getEmail()))))
                .andExpect(status().isOk());
        String forgot = receiveOtp(account);
        confirm(account, OLD_PASSWORD, NEW_PASSWORD, forgot).andExpect(jsonPath("$.code").value(40022));
        assertThat(reload().getOtpPurpose()).isEqualTo(OtpPurpose.FORGOT_PASSWORD);
        assertThat(reload().getOtpFailedAttempts()).isZero();

        now.set(START.plusSeconds(60));
        request(account, OLD_PASSWORD).andExpect(status().isOk());
        String change = receiveOtp(account);
        mvc.perform(post("/api/v1/auth/reset-password").contentType(APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("email", account.getEmail(),
                                "otpCode", change, "newPassword", NEW_PASSWORD))))
                .andExpect(jsonPath("$.code").value(40022));
        confirm(account, OLD_PASSWORD, NEW_PASSWORD, change).andExpect(status().isOk());
    }

    @Test
    void simultaneousConfirmationsCanConsumeTheCodeOnlyOnce() throws Exception {
        request(account, OLD_PASSWORD).andExpect(status().isOk());
        String otp = receiveOtp(account);
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> {
                start.await();
                return confirm(account, OLD_PASSWORD, NEW_PASSWORD, otp).andReturn().getResponse().getStatus();
            });
            String other = UUID.randomUUID().toString();
            var second = executor.submit(() -> {
                start.await();
                return confirm(account, OLD_PASSWORD, other, otp).andReturn().getResponse().getStatus();
            });
            start.countDown();
            assertThat(java.util.List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 400);
            String savedHash = reload().getPasswordHash();
            assertThat(passwords.matches(NEW_PASSWORD, savedHash) ^ passwords.matches(other, savedHash)).isTrue();
        }
        assertThat(reload().getOtpCode()).isNull();
    }

    @Test
    void smtpFailureDoesNotIssueAnOtpOrSetACooldown() throws Exception {
        doThrow(new MailSendException("local fixture failure")).when(mail).send(any(MimeMessage.class));
        request(account, OLD_PASSWORD).andExpect(status().isServiceUnavailable());
        assertThat(reload().getOtpCode()).isNull();
        assertThat(reload().getOtpLastSentAt()).isNull();
    }

    @Test
    void failedResendKeepsTheEarlierCodeValid() throws Exception {
        request(account, OLD_PASSWORD).andExpect(status().isOk());
        String otp = receiveOtp(account);

        now.set(START.plusSeconds(60));
        doThrow(new MailSendException("local fixture failure")).when(mail).send(any(MimeMessage.class));
        request(account, OLD_PASSWORD).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value(50301));
        assertThat(reload().getOtpLastSentAt()).isEqualTo(START);

        confirm(account, OLD_PASSWORD, NEW_PASSWORD, otp).andExpect(status().isOk());
    }

    @Test
    void changeCodeLifetimeAndCooldownStartWhenSmtpAcceptsTheMessage() throws Exception {
        Instant deliveredAt = START.plusSeconds(12);
        doAnswer(answer -> {
            messages.add(answer.getArgument(0));
            now.set(deliveredAt);
            return null;
        }).when(mail).send(any(MimeMessage.class));

        request(account, OLD_PASSWORD).andExpect(status().isOk());

        User saved = reload();
        assertThat(saved.getOtpLastSentAt()).isEqualTo(deliveredAt);
        assertThat(saved.getOtpExpiresAt()).isEqualTo(deliveredAt.plusSeconds(300));
    }

    private User createAccount() {
        return users.save(User.builder().email(UUID.randomUUID() + "@example.test")
                .fullName("OTP fixture").role(Role.ROLE_ADMIN).passwordHash(passwords.encode(OLD_PASSWORD)).build());
    }

    private User reload() {
        return users.findById(account.getId()).orElseThrow();
    }

    private String receiveOtp(User recipient) throws Exception {
        MimeMessage message = messages.poll(5, TimeUnit.SECONDS);
        assertThat(message).isNotNull();
        assertThat(message.getAllRecipients()).hasSize(1);
        assertThat(message.getAllRecipients()[0].toString()).isEqualTo(recipient.getEmail());
        var body = message.getContent();
        while (body instanceof jakarta.mail.Multipart parts) {
            body = parts.getBodyPart(0).getContent();
        }
        var match = SIX_DIGITS.matcher(body.toString());
        assertThat(match.find()).isTrue();
        return match.group();
    }

    private ResultActions request(User actor, String currentPassword) throws Exception {
        return mvc.perform(post("/api/v1/users/me/password/otp").with(user(new CustomUserDetails(actor)))
                .contentType(APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("currentPassword", currentPassword))));
    }

    private ResultActions confirm(User actor, String currentPassword, String newPassword, String code) throws Exception {
        return mvc.perform(put("/api/v1/users/me/password").with(user(new CustomUserDetails(actor)))
                .contentType(APPLICATION_JSON).content(mapper.writeValueAsString(Map.of(
                        "currentPassword", currentPassword, "newPassword", newPassword, "otpCode", code))));
    }
}
