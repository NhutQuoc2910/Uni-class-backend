package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.dto.request.admin.CreateAdminUserRequest;
import vn.edu.uit.edulens.dto.response.admin.AdminUserDetailResponse;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.PendingRegistrationRepository;
import vn.edu.uit.edulens.repository.UserRepository;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AdminUserProvisioningService {
    private final PendingRegistrationRepository registrations;
    private final UserRepository users;
    private final AcademicCodeIssuer academicCodes;
    private final PasswordEncoder passwords;
    private final AdminAuditService audit;
    private final Clock clock;

    @Transactional
    public AdminUserDetailResponse create(UUID actorId, CreateAdminUserRequest request) {
        if (request.role() != Role.ROLE_STUDENT && request.role() != Role.ROLE_LECTURER) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Chỉ có thể tạo tài khoản sinh viên hoặc giảng viên");
        }
        String email = request.email();
        if (!email.endsWith("@gmail.com")) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Vui lòng sử dụng địa chỉ Gmail");
        }
        if (request.password().getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Mật khẩu không được vượt quá 72 byte UTF-8");
        }
        String phone = AdminContactFields.phone(request.phone());
        String fullName = AdminContactFields.fullName(request.fullName());

        registrations.lockRegistrationEmail(email);
        Instant now = clock.instant();
        if (users.existsByEmail(email)) {
            throw new AppException(ErrorCode.ADMIN_USER_EMAIL_CONFLICT);
        }
        if (phone != null && users.existsByPhone(phone)) {
            throw new AppException(ErrorCode.ADMIN_USER_PHONE_CONFLICT);
        }
        registrations.findByEmail(email).ifPresent(pending -> {
            if (now.isBefore(pending.getOtpExpiresAt())) {
                throw new AppException(ErrorCode.ADMIN_USER_REGISTRATION_PENDING);
            }
            registrations.delete(pending);
        });

        User user = User.builder().email(email).phone(phone).fullName(fullName)
                .role(request.role()).passwordHash(passwords.encode(request.password())).build();
        academicCodes.issue(user, request.academicUnitKey(), now);
        try {
            users.saveAndFlush(user);
        } catch (DataIntegrityViolationException ex) {
            throw new AppException(conflictCode(ex));
        }
        audit.record(actorId, "USER", user.getId().toString(), "CREATE", List.of());
        return AdminUserDetailResponse.from(user, 0, 0);
    }

    static ErrorCode conflictCode(DataIntegrityViolationException ex) {
        if (ex.getCause() instanceof ConstraintViolationException violation && violation.getConstraintName() != null) {
            return switch (violation.getConstraintName()) {
                case "users_email_key" -> ErrorCode.ADMIN_USER_EMAIL_CONFLICT;
                case "users_phone_key" -> ErrorCode.ADMIN_USER_PHONE_CONFLICT;
                case "users_student_id_key", "users_lecturer_id_key" -> ErrorCode.ADMIN_USER_CODE_CONFLICT;
                default -> ErrorCode.INTERNAL_SERVER_ERROR;
            };
        }
        return ErrorCode.INTERNAL_SERVER_ERROR;
    }
}
