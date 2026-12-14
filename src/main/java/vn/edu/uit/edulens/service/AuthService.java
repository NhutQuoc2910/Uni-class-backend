package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.dto.request.*;
import vn.edu.uit.edulens.dto.response.AuthResponse;
import vn.edu.uit.edulens.dto.response.ChangePasswordOtpResponse;
import vn.edu.uit.edulens.dto.response.UserResponse;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.UserStatus;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.UserRepository;
import vn.edu.uit.edulens.security.JwtTokenProvider;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import vn.edu.uit.edulens.entity.PendingRegistration;
import vn.edu.uit.edulens.entity.enums.OtpPurpose;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.repository.PendingRegistrationRepository;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import vn.edu.uit.edulens.dto.response.AcademicUnitResponse;
import java.time.Duration;
import java.time.Instant;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    private static final long REGISTRATION_OTP_COOLDOWN_SECONDS = 30;
    private static final long ACCOUNT_OTP_COOLDOWN_SECONDS = 60;
    private static final long ACCOUNT_OTP_LIFETIME_SECONDS = 300;
    private static final int ACCOUNT_OTP_MAX_ATTEMPTS = 5;

    private final UserRepository userRepository;
    private final PendingRegistrationRepository pendingRegistrationRepository;
    private final EmailService emailService;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider jwtTokenProvider;
    private final AcademicCodeIssuer academicCodeIssuer;
    private Clock clock = Clock.systemUTC();

    @Autowired(required = false)
    void setClock(Clock clock) {
        this.clock = clock;
    }

    public List<AcademicUnitResponse> academicUnits(Role role) {
        return academicCodeIssuer.list(role);
    }

    private final SecureRandom secureRandom = new SecureRandom();
    @Value("${jwt.otp-hmac-secret:${OTP_HMAC_SECRET:UniClassDefaultHmacSecretKey2026Fixed}}")
    private String otpHmacSecret;
   
    @Transactional(readOnly = true)
    public AuthResponse login(LoginRequest request) {
        String identifier = request.getIdentifier().trim();
        User user = userRepository.findByEmailOrPhone(identifier.toLowerCase(Locale.ROOT), identifier)
                .orElseThrow(() -> new AppException(ErrorCode.INVALID_CREDENTIALS));

        if (!passwordEncoder.matches(request.getPassword(), user.getPasswordHash())) {
            throw new AppException(ErrorCode.INVALID_CREDENTIALS);
        }

        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new AppException(ErrorCode.ACCOUNT_LOCKED);
        }

        String token = jwtTokenProvider.generateToken(user);
        return AuthResponse.builder()
                .accessToken(token)
                .tokenType("Bearer")
                .user(UserResponse.fromUser(user))
                .build();
    }

    @Transactional
    public String forgotPassword(ForgotPasswordRequest request) {
        String email = request.getEmail().trim().toLowerCase(Locale.ROOT);
        User user = lockedAccount(email);
        String code = prepareAccountOtp(user, OtpPurpose.FORGOT_PASSWORD);
        startAccountOtpWindow(user);
        emailService.sendOtpEmail(user.getEmail(), code, OtpPurpose.FORGOT_PASSWORD);
        return "Mã OTP gồm 6 chữ số đã được gửi tới email của bạn";
    }

    @Transactional
    public ChangePasswordOtpResponse requestChangePasswordOtp(UUID userId, RequestChangePasswordOtpRequest request) {
        User user = verifyCurrentPassword(userId, request.currentPassword());
        String code = prepareAccountOtp(user, OtpPurpose.CHANGE_PASSWORD);
        emailService.sendChangePasswordOtp(user.getEmail(), code);
        startAccountOtpWindow(user);

        String email = user.getEmail();
        String masked = email.substring(0, email.offsetByCodePoints(0, 1)) + "***"
                + email.substring(email.lastIndexOf('@'));
        return new ChangePasswordOtpResponse(ACCOUNT_OTP_LIFETIME_SECONDS, ACCOUNT_OTP_COOLDOWN_SECONDS, masked);
    }

    @Transactional(noRollbackFor = OtpStateChanged.class)
    public void changePassword(UUID userId, ChangePasswordRequest request) {
        User user = verifyCurrentPassword(userId, request.getCurrentPassword());
        if (passwordEncoder.matches(request.getNewPassword(), user.getPasswordHash())) {
            throw new AppException(ErrorCode.SAME_AS_OLD_PASSWORD);
        }
        validateOtp(user, request.getOtpCode(), OtpPurpose.CHANGE_PASSWORD);
        updatePassword(user, request.getNewPassword());
    }

    private User verifyCurrentPassword(UUID userId, String currentPassword) {
        User user = userRepository.findForUpdateById(userId)
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new AppException(ErrorCode.ACCOUNT_LOCKED);
        }
        if (!passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
            throw new AppException(ErrorCode.WRONG_CURRENT_PASSWORD);
        }
        return user;
    }

    private User lockedAccount(String email) {
        return userRepository.findForUpdateByEmail(email)
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
    }

    private String prepareAccountOtp(User user, OtpPurpose purpose) {
        Instant now = clock.instant();
        if (user.getOtpLastSentAt() != null
                && now.isBefore(user.getOtpLastSentAt().plusSeconds(ACCOUNT_OTP_COOLDOWN_SECONDS))) {
            throw new AppException(ErrorCode.OTP_RESEND_TOO_SOON);
        }

        String code;
        do {
            code = String.format(Locale.ROOT, "%06d", secureRandom.nextInt(1_000_000));
        } while (user.getOtpPurpose() != null
                && matchesOtp(user.getEmail(), user.getOtpPurpose(), code, user.getOtpCode()));

        user.setOtpCode(hashOtp(user.getEmail(), purpose, code));
        user.setOtpPurpose(purpose);
        user.setOtpFailedAttempts(0);
        return code;
    }

    private void startAccountOtpWindow(User user) {
        Instant now = clock.instant();
        user.setOtpExpiresAt(now.plusSeconds(ACCOUNT_OTP_LIFETIME_SECONDS));
        user.setOtpLastSentAt(now);
    }

    // Only OTP failures that change the attempt count or clear stale state need to commit.
    private static final class OtpStateChanged extends AppException {
        private OtpStateChanged(ErrorCode errorCode) {
            super(errorCode);
        }
    }

    @Transactional(noRollbackFor = OtpStateChanged.class)
    public boolean verifyOtp(VerifyOtpRequest request) {

        String email = request.getEmail().trim().toLowerCase(Locale.ROOT);
        String inputOtp = request.getOtpCode().trim();

        // LUỒNG 1: XÁC THỰC ĐĂNG KÝ
        if (request.getPurpose() == OtpPurpose.REGISTER) {
            pendingRegistrationRepository.lockRegistrationEmail(email);

            PendingRegistration pending = pendingRegistrationRepository
                    .findByEmail(email)
                    .orElseThrow(() ->
                            new AppException(ErrorCode.REGISTRATION_DATA_NOT_FOUND)
                    );

            // Kiểm tra OTP đã tồn tại
            if (pending.getOtpHash() == null ||
                    pending.getOtpExpiresAt() == null) {
                throw new AppException(ErrorCode.OTP_NOT_FOUND);
            }

            // Kiểm tra hết hạn
            if (!clock.instant().isBefore(pending.getOtpExpiresAt())) {
                pendingRegistrationRepository.delete(pending);
                throw new OtpStateChanged(ErrorCode.OTP_EXPIRED);
            }

            // Giới hạn 5 lần nhập sai
            if (pending.getFailedAttempts() >= 5) {
                pendingRegistrationRepository.delete(pending);
                throw new OtpStateChanged(ErrorCode.OTP_MAX_ATTEMPTS_EXCEEDED);
            }

            // Kiểm tra OTP
            if (!matchesOtp(
                    email,
                    OtpPurpose.REGISTER,
                    inputOtp,
                    pending.getOtpHash()
            )) {
                pending.setFailedAttempts(
                        pending.getFailedAttempts() + 1
                );

                if (pending.getFailedAttempts() >= 5) {
                    pendingRegistrationRepository.delete(pending);
                    throw new OtpStateChanged(
                            ErrorCode.OTP_MAX_ATTEMPTS_EXCEEDED
                    );
                }

                pendingRegistrationRepository.save(pending);
                throw new OtpStateChanged(ErrorCode.INVALID_OTP);
            }

            // Kiểm tra lại email và số điện thoại trước khi tạo User
            if (userRepository.existsByEmail(email)) {
                pendingRegistrationRepository.delete(pending);
                throw new OtpStateChanged(ErrorCode.USER_ALREADY_EXISTS);
            }

            if (pending.getPhone() != null &&
                    !pending.getPhone().isBlank() &&
                    userRepository.existsByPhone(pending.getPhone())) {
                pendingRegistrationRepository.delete(pending);
                throw new OtpStateChanged(ErrorCode.PHONE_ALREADY_EXISTS);
            }

            // Chỉ tạo tài khoản sau khi OTP hợp lệ
            User user = User.builder()
                    .email(pending.getEmail())
                    .phone(pending.getPhone())
                    .fullName(pending.getFullName())
                    .passwordHash(pending.getPasswordHash())
                    .role(pending.getRole())
                    .status(UserStatus.ACTIVE)
                    .build();

            academicCodeIssuer.issue(user, pending.getAcademicUnitKey(), clock.instant());
            userRepository.save(user);

            // Xóa dữ liệu đăng ký tạm
            pendingRegistrationRepository.delete(pending);

            log.info("Registered verified user: {}", email);

            return true;
        }

        if (request.getPurpose() == OtpPurpose.FORGOT_PASSWORD) {
            validateOtp(lockedAccount(email), inputOtp, OtpPurpose.FORGOT_PASSWORD);
            return true;
        }

        throw new AppException(ErrorCode.INVALID_OTP_PURPOSE);
    }

    @Transactional(noRollbackFor = OtpStateChanged.class)
    public String resetPassword(ResetPasswordRequest request) {
        String email = request.getEmail().trim().toLowerCase(Locale.ROOT);
        User user = lockedAccount(email);
        validateOtp(user, request.getOtpCode().trim(), OtpPurpose.FORGOT_PASSWORD);

        if (passwordEncoder.matches(request.getNewPassword(), user.getPasswordHash())) {
            throw new AppException(ErrorCode.SAME_AS_OLD_PASSWORD);
        }
        updatePassword(user, request.getNewPassword());
        return "Đặt lại mật khẩu thành công";
    }

    private void updatePassword(User user, String password) {
        user.setPasswordHash(passwordEncoder.encode(password));
        clearAccountOtp(user);
    }

    private void validateOtp(User user, String inputOtp, OtpPurpose expectedPurpose) {
        if (user.getOtpCode() == null || user.getOtpExpiresAt() == null || user.getOtpPurpose() == null) {
            throw new AppException(ErrorCode.OTP_NOT_FOUND);
        }
        if (user.getOtpPurpose() != expectedPurpose) {
            throw new AppException(ErrorCode.INVALID_OTP_PURPOSE);
        }
        if (!clock.instant().isBefore(user.getOtpExpiresAt())) {
            clearAccountOtp(user);
            throw new OtpStateChanged(ErrorCode.OTP_EXPIRED);
        }
        if (user.getOtpFailedAttempts() >= ACCOUNT_OTP_MAX_ATTEMPTS) {
            clearAccountOtp(user);
            throw new OtpStateChanged(ErrorCode.OTP_MAX_ATTEMPTS_EXCEEDED);
        }
        if (!matchesOtp(user.getEmail(), expectedPurpose, inputOtp, user.getOtpCode())) {
            int failedAttempts = user.getOtpFailedAttempts() + 1;
            user.setOtpFailedAttempts(failedAttempts);
            if (failedAttempts >= ACCOUNT_OTP_MAX_ATTEMPTS) {
                clearAccountOtp(user);
                throw new OtpStateChanged(ErrorCode.OTP_MAX_ATTEMPTS_EXCEEDED);
            }
            throw new OtpStateChanged(ErrorCode.INVALID_OTP);
        }
    }

    private void clearAccountOtp(User user) {
        user.setOtpCode(null);
        user.setOtpExpiresAt(null);
        user.setOtpPurpose(null);
        user.setOtpFailedAttempts(0);
    }

    private String hashOtp(
            String email,
            OtpPurpose purpose,
            String otpCode
    ) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");

            SecretKeySpec secretKey = new SecretKeySpec(
                    otpHmacSecret.getBytes(StandardCharsets.UTF_8),
                    "HmacSHA256"
            );

            mac.init(secretKey);

            String data = email.trim().toLowerCase(Locale.ROOT)
                    + "|" + purpose.name()
                    + "|" + otpCode.trim();

            byte[] hashBytes = mac.doFinal(
                    data.getBytes(StandardCharsets.UTF_8)
            );

            return HexFormat.of().formatHex(hashBytes);

        } catch (Exception e) {
            throw new IllegalStateException("Không thể tạo HMAC OTP", e);
        }
    }
    private boolean matchesOtp(
            String email,
            OtpPurpose purpose,
            String inputOtp,
            String storedHash
    ) {
        if (storedHash == null || storedHash.length() != 64) {
            return false;
        }

        try {
            byte[] inputBytes = HexFormat.of().parseHex(
                    hashOtp(email, purpose, inputOtp)
            );

            byte[] storedBytes = HexFormat.of().parseHex(storedHash);

            return MessageDigest.isEqual(inputBytes, storedBytes);

        } catch (IllegalArgumentException e) {
            return false;
        }
    }
    @Transactional
    public String sendOtp(SendOtpRequest request) {

        // Chỉ xử lý OTP đăng ký ở hàm này
        if (request.getPurpose() != OtpPurpose.REGISTER) {
            throw new AppException(ErrorCode.INVALID_OTP_PURPOSE);
        }

        String email = request.getEmail().trim().toLowerCase(Locale.ROOT);

        pendingRegistrationRepository.lockRegistrationEmail(email);
        // Kiểm tra email đã đăng ký chưa
        if (userRepository.existsByEmail(email)) {
            throw new AppException(ErrorCode.USER_ALREADY_EXISTS);
        }

        // Chuẩn hóa và kiểm tra số điện thoại
        String phone = request.getPhone();

        if (phone != null && !phone.isBlank()) {
            phone = phone.trim();

            if (userRepository.existsByPhone(phone)) {
                throw new AppException(ErrorCode.PHONE_ALREADY_EXISTS);
            }
        } else {
            phone = null;
        }

        // Kiểm tra thông tin đăng ký
        if (request.getFullName() == null || request.getFullName().isBlank()
                || request.getPassword() == null || request.getPassword().isBlank()
                || request.getPassword().length() < 6
                || request.getRole() == null) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }

        // Không cho phép tự đăng ký ADMIN
        Role role = request.getRole();

        if (role != Role.ROLE_STUDENT && role != Role.ROLE_LECTURER) {
            throw new AppException(ErrorCode.INVALID_OTP_PURPOSE);
        }

        if (request.getAcademicUnitKey() == null || request.getAcademicUnitKey().isBlank()) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Vui lòng chọn ngành hoặc đơn vị và gửi lại yêu cầu đăng ký");
        }
        var unit = academicCodeIssuer.requireUnit(role, request.getAcademicUnitKey());

        String fullName = request.getFullName().trim();
        Instant now = clock.instant();
        PendingRegistration pending = pendingRegistrationRepository.findByEmail(email).orElse(null);

        if (pending == null) {
            pending = PendingRegistration.builder().email(email).build();
        } else if (pending.getLastSentAt() != null
                && now.isBefore(pending.getLastSentAt().plusSeconds(REGISTRATION_OTP_COOLDOWN_SECONDS))
                && pending.getOtpHash() != null
                && pending.getOtpExpiresAt() != null
                && now.isBefore(pending.getOtpExpiresAt())) {
            throw new AppException(ErrorCode.OTP_RESEND_TOO_SOON);
        }

        pending.setPhone(phone);
        pending.setFullName(fullName);
        pending.setPasswordHash(passwordEncoder.encode(request.getPassword()));
        pending.setRole(role);
        pending.setAcademicUnitKey(unit.key());

        String otpCode;
        String otpHash;
        do {
            otpCode = String.format(Locale.ROOT, "%06d", secureRandom.nextInt(1_000_000));
            otpHash = hashOtp(email, OtpPurpose.REGISTER, otpCode);
        } while (otpHash.equals(pending.getOtpHash()));

        pending.setOtpHash(otpHash);
        pending.setOtpExpiresAt(now.plus(Duration.ofMinutes(5)));
        pending.setFailedAttempts(0);
        pending.setLastSentAt(now);

        pendingRegistrationRepository.save(pending);

        // Gửi OTP qua email
        emailService.sendOtpEmail(
                email,
                otpCode,
                OtpPurpose.REGISTER
        );

        return "Mã OTP đăng ký đã được gửi tới email của bạn";
    }
}
