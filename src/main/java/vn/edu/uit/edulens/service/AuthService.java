package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.dto.request.*;
import vn.edu.uit.edulens.dto.response.AuthResponse;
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
import java.util.Objects;
import org.springframework.beans.factory.annotation.Autowired;
import vn.edu.uit.edulens.dto.response.AcademicUnitResponse;
import java.time.Duration;
import java.time.Instant;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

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

        User user = userRepository.findByEmail(email)
                .orElseThrow(() ->
                        new AppException(ErrorCode.USER_NOT_FOUND)
                );

        Instant now = clock.instant();

        // Giới hạn thời gian gửi lại OTP: tối thiểu 60 giây
        if (user.getOtpLastSentAt() != null &&
                now.isBefore(user.getOtpLastSentAt().plusSeconds(60))) {

            throw new AppException(ErrorCode.OTP_RESEND_TOO_SOON);
        }

        // Tạo OTP ngẫu nhiên gồm 6 chữ số
        String otpCode = String.format(
                Locale.ROOT, "%06d",
                secureRandom.nextInt(1_000_000)
        );

        // Lưu HMAC thay vì OTP gốc
        user.setOtpCode(
                hashOtp(email, OtpPurpose.FORGOT_PASSWORD, otpCode)
        );

        // Thiết lập mục đích và thời hạn OTP
        user.setOtpPurpose(OtpPurpose.FORGOT_PASSWORD);
        user.setOtpExpiresAt(
                now.plus(Duration.ofMinutes(5))
        );

        // Reset số lần nhập OTP sai khi cấp mã mới
        user.setOtpFailedAttempts(0);

        // Lưu thời điểm gửi OTP để giới hạn gửi lại
        user.setOtpLastSentAt(now);

        userRepository.save(user);

        // Gửi OTP qua email
        emailService.sendOtpEmail(
                email,
                otpCode,
                OtpPurpose.FORGOT_PASSWORD
        );

        return "Mã OTP gồm 6 chữ số đã được gửi tới email của bạn";
    }
    // Only pre-issuance OTP failures need their attempt count or cleanup committed.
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

        // LUỒNG 2: QUÊN MẬT KHẨU (tạm giữ logic cũ)
        if (request.getPurpose() == OtpPurpose.FORGOT_PASSWORD) {

            User user = userRepository.findByEmail(email)
                    .orElseThrow(() ->
                            new AppException(ErrorCode.USER_NOT_FOUND)
                    );

            validateOtp(
                user,
                inputOtp,
                OtpPurpose.FORGOT_PASSWORD
            );

            return true;
        }

        throw new AppException(ErrorCode.INVALID_OTP_PURPOSE);
    }
    @Transactional(noRollbackFor = AppException.class)
    public String resetPassword(ResetPasswordRequest request) {

        String email = request.getEmail().trim().toLowerCase(Locale.ROOT);

        User user = userRepository.findByEmail(email)
                .orElseThrow(() ->
                        new AppException(ErrorCode.USER_NOT_FOUND)
                );

        // Xác thực OTP dành riêng cho chức năng quên mật khẩu
        validateOtp(
                user,
                request.getOtpCode().trim(),
                OtpPurpose.FORGOT_PASSWORD
        );

        if (passwordEncoder.matches(request.getNewPassword(), user.getPasswordHash())) {
            throw new AppException(ErrorCode.SAME_AS_OLD_PASSWORD);
        }

        // Cập nhật mật khẩu mới bằng BCrypt
        user.setPasswordHash(
                passwordEncoder.encode(request.getNewPassword())
        );

        // Xóa thông tin OTP sau khi đặt lại mật khẩu thành công
        user.setOtpCode(null);
        user.setOtpExpiresAt(null);
        user.setOtpPurpose(null);

        // Reset số lần nhập OTP sai
        user.setOtpFailedAttempts(0);

        // Lưu thay đổi
        userRepository.save(user);

        log.info("Password reset successfully for user: {}", email);

        return "Đặt lại mật khẩu thành công";
    }
    private boolean validateOtp(User user, String inputOtp, OtpPurpose expectedPurpose) {

        // 1. Kiểm tra OTP có tồn tại và đủ thông tin không
        if (user.getOtpCode() == null
                || user.getOtpExpiresAt() == null
                || user.getOtpPurpose() == null) {
            throw new AppException(ErrorCode.OTP_NOT_FOUND);
        }

        // 2. Kiểm tra OTP có đúng mục đích không
        if (user.getOtpPurpose() != expectedPurpose) {
            throw new AppException(ErrorCode.INVALID_OTP_PURPOSE);
        }

        // 3. Kiểm tra OTP đã hết hạn chưa
        if (!clock.instant().isBefore(user.getOtpExpiresAt())) {

            // Xóa OTP hết hạn
            user.setOtpCode(null);
            user.setOtpExpiresAt(null);
            user.setOtpPurpose(null);
            user.setOtpFailedAttempts(0);

            throw new OtpStateChanged(ErrorCode.OTP_EXPIRED);
        }

        // 4. Kiểm tra số lần nhập sai đã đạt giới hạn chưa
        if (user.getOtpFailedAttempts() >= 5) {

            // Vô hiệu hóa OTP
            user.setOtpCode(null);
            user.setOtpExpiresAt(null);
            user.setOtpPurpose(null);
            user.setOtpFailedAttempts(0);

            throw new OtpStateChanged(ErrorCode.OTP_MAX_ATTEMPTS_EXCEEDED);
        }

        // 5. So sánh OTP nhập vào với HMAC đã lưu trong database
       if (!matchesOtp(
            user.getEmail(),
            expectedPurpose,
            inputOtp,
            user.getOtpCode()
        )) {

            // Tăng số lần nhập sai
            int failedAttempts = user.getOtpFailedAttempts() + 1;
            user.setOtpFailedAttempts(failedAttempts);

            // Nếu đã sai đủ 5 lần thì vô hiệu hóa OTP
            if (failedAttempts >= 5) {
                user.setOtpCode(null);
                user.setOtpExpiresAt(null);
                user.setOtpPurpose(null);
                user.setOtpFailedAttempts(0);

                throw new OtpStateChanged(ErrorCode.OTP_MAX_ATTEMPTS_EXCEEDED);
            }

            throw new OtpStateChanged(ErrorCode.INVALID_OTP);
        }

        // 6. OTP hợp lệ
        return true;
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
                && now.isBefore(pending.getLastSentAt().plusSeconds(60))
                && pending.getOtpHash() != null
                && pending.getOtpExpiresAt() != null
                && now.isBefore(pending.getOtpExpiresAt())) {
            if (Objects.equals(phone, pending.getPhone())
                    && fullName.equals(pending.getFullName())
                    && role == pending.getRole()
                    && unit.key().equals(pending.getAcademicUnitKey())
                    && passwordEncoder.matches(request.getPassword(), pending.getPasswordHash())) {
                return "Mã OTP đã được gửi trước đó vào email của bạn. Vui lòng kiểm tra hộp thư.";
            }

            throw new AppException(ErrorCode.OTP_RESEND_TOO_SOON,
                    "Thông tin đăng ký đã thay đổi. Hãy đợi đủ 60 giây kể từ lần gửi trước rồi yêu cầu mã OTP mới.");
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
