package vn.edu.uit.edulens.service;

import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.dto.request.admin.PatchAdminUserRequest;
import vn.edu.uit.edulens.dto.response.admin.AdminPageResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminUserDetailResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminUserResponse;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.AdminUserLifecycleStatus;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.entity.enums.UserStatus;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.UserRepository;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

@Service
@RequiredArgsConstructor
public class AdminUserService {

    private static final List<Role> MANAGED_ROLES = List.of(Role.ROLE_STUDENT, Role.ROLE_LECTURER);
    static final Sort USER_SORT = Sort.by("fullName", "id");

    private final UserRepository users;
    private final ClassMemberRepository classMembers;
    private final CourseClassRepository courseClasses;
    private final AdminAuditService audit;
    private final Clock clock;
    private final vn.edu.uit.edulens.repository.PendingRegistrationRepository registrations;
    private final vn.edu.uit.edulens.repository.NotificationEventStore notifications;
    private final vn.edu.uit.edulens.repository.AttendanceSessionRepository attendanceSessions;

    @Transactional(readOnly = true)
    public AdminPageResponse<AdminUserResponse> listUsers(String q, Role role, UserStatus status, int page, int size) {
        return listUsers(q, role, status, null, page, size);
    }

    @Transactional(readOnly = true)
    public AdminPageResponse<AdminUserResponse> listUsers(String q, Role role, UserStatus status,
                                                         AdminUserLifecycleStatus lifecycle, int page, int size) {
        return AdminPageResponse.from(users.findAll(buildUserSpec(q, role, status, lifecycle), AdminQuery.page(page, size, "fullName"))
                .map(AdminUserResponse::from));
    }

    Specification<User> buildUserSpec(String q, Role role, UserStatus status, AdminUserLifecycleStatus lifecycle) {
        if (role != null && !MANAGED_ROLES.contains(role)) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Vai trò tài khoản không hợp lệ");
        }

        UserStatus effectiveStatus = lifecycle == null ? status
                : lifecycle == AdminUserLifecycleStatus.ACTIVE ? UserStatus.ACTIVE : UserStatus.LOCKED;
        if (status != null && status != effectiveStatus) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Bộ lọc trạng thái tài khoản không nhất quán");
        }

        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(root.get("role").in(role == null ? MANAGED_ROLES : List.of(role)));
            predicates.add(lifecycle == AdminUserLifecycleStatus.ARCHIVED
                    ? cb.isNotNull(root.get("archivedAt")) : cb.isNull(root.get("archivedAt")));
            if (effectiveStatus != null) {
                predicates.add(cb.equal(root.get("status"), effectiveStatus));
            }
            if (q != null && !q.isBlank()) {
                String search = AdminQuery.likePattern(q);
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("fullName")), search, '!'),
                        cb.like(cb.lower(root.get("email")), search, '!'),
                        cb.like(cb.lower(root.get("studentId")), search, '!'),
                        cb.like(cb.lower(root.get("lecturerId")), search, '!')
                ));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    @Transactional(readOnly = true)
    public AdminUserDetailResponse getUserDetail(UUID id) {
        User user = users.findById(id).orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
        if (!MANAGED_ROLES.contains(user.getRole())) {
            throw new AppException(ErrorCode.USER_NOT_FOUND);
        }
        return detail(user);
    }

    private AdminUserDetailResponse detail(User user) {
        UUID id = user.getId();
        long enrolled = user.getRole() == Role.ROLE_STUDENT ? classMembers.countByStudentId(id) : 0L;
        long teaching = user.getRole() == Role.ROLE_LECTURER ? courseClasses.countByLecturerId(id) : 0L;
        return AdminUserDetailResponse.from(user, enrolled, teaching);
    }

    @Transactional
    public AdminUserDetailResponse updateProfile(UUID actorId, UUID id, PatchAdminUserRequest request) {
        User user = lockManagedUser(id);
        var fields = request.fields();
        boolean lecturer = user.getRole() == Role.ROLE_LECTURER;
        if (!lecturer && fields.keySet().stream().anyMatch(
                key -> key.equals("academicDegree") || key.equals("academicRank") || key.equals("position"))) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Học vị, học hàm và chức vụ chỉ áp dụng cho giảng viên");
        }

        var changed = new ArrayList<String>();
        apply(fields, "fullName", user.getFullName(), AdminContactFields::fullName, user::setFullName, changed);
        apply(fields, "phone", user.getPhone(), AdminContactFields::phone, phone -> {
            if (phone != null && users.existsByPhone(phone)) {
                throw new AppException(ErrorCode.ADMIN_USER_PHONE_CONFLICT);
            }
            user.setPhone(phone);
        }, changed);
        apply(fields, "academicDegree", user.getAcademicDegree(), AdminUserService::optionalTitle, user::setAcademicDegree, changed);
        apply(fields, "academicRank", user.getAcademicRank(), AdminUserService::optionalTitle, user::setAcademicRank, changed);
        apply(fields, "position", user.getPosition(), AdminUserService::optionalTitle, user::setPosition, changed);
        if (!changed.isEmpty()) {
            try {
                users.flush();
            } catch (DataIntegrityViolationException ex) {
                throw new AppException(AdminUserProvisioningService.conflictCode(ex));
            }
            audit.record(actorId, "USER", id.toString(), "UPDATE", changed);
        }
        return detail(user);
    }

    @Transactional
    public AdminUserResponse updateStatus(UUID actorId, UUID id, UserStatus status) {
        User user = lockManagedUser(id);
        if (user.getArchivedAt() != null) {
            throw new AppException(ErrorCode.ADMIN_USER_ARCHIVED);
        }
        if (user.getStatus() != status) {
            user.setStatus(status);
            audit.record(actorId, "USER", id.toString(), status == UserStatus.LOCKED ? "LOCK" : "UNLOCK", List.of("status"));
        }
        return AdminUserResponse.from(user);
    }

    @Transactional
    public AdminUserResponse setArchived(UUID actorId, UUID id, boolean archive) {
        User user = lockManagedUser(id);
        if (archive == (user.getArchivedAt() != null)) {
            return AdminUserResponse.from(user);
        }
        if (archive && user.getRole() == Role.ROLE_LECTURER
                && courseClasses.existsByLecturerIdAndStatus(id, ClassStatus.ACTIVE)) {
            throw new AppException(ErrorCode.ADMIN_USER_ACTIVE_CLASSES);
        }

        var changed = new ArrayList<String>();
        if (user.getStatus() != UserStatus.LOCKED) {
            user.setStatus(UserStatus.LOCKED);
            changed.add("status");
        }
        user.setArchivedAt(archive ? clock.instant() : null);
        changed.add("archivedAt");
        audit.record(actorId, "USER", id.toString(), archive ? "ARCHIVE" : "RESTORE", changed);
        return AdminUserResponse.from(user);
    }

    @Transactional
    public void delete(UUID actorId, UUID id) {
        String email = users.findById(id).orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND)).getEmail();
        registrations.lockRegistrationEmail(email);
        List<UUID> involved = courseClasses.findClassIdsForAccountDeletion(id);
        if (!involved.isEmpty()) {
            courseClasses.lockClassIdsForAccountDeletion(involved);
            attendanceSessions.lockOpenSessionIdsForAccountDeletion(involved);
        }
        User user = lockManagedUser(id);
        if (!involved.containsAll(courseClasses.findClassIdsForAccountDeletion(id))) {
            // Assignment and enrollment take the class lock before the user lock.
            throw new AppException(ErrorCode.ADMIN_USER_DELETE_CONFLICT);
        }
        if (user.getRole() == Role.ROLE_LECTURER) {
            for (var course : courseClasses.findByLecturerId(id)) {
                course.setLecturer(null);
                audit.record(actorId, "CLASS", course.getId().toString(), "UPDATE", List.of("lecturerId"));
            }
        }
        notifications.deleteForAccount(id, email);
        registrations.deleteByEmail(email);
        users.delete(user);
        audit.record(actorId, "USER", id.toString(), "DELETE", List.of());
    }

    private User lockManagedUser(UUID id) {
        User user = users.findForUpdateById(id).orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
        if (!MANAGED_ROLES.contains(user.getRole())) {
            throw new AppException(ErrorCode.FORBIDDEN, "Chỉ có thể quản lý tài khoản sinh viên và giảng viên");
        }
        return user;
    }

    private static void apply(Map<String, String> fields, String field, String current, UnaryOperator<String> normalize,
                              Consumer<String> setter, List<String> changes) {
        if (!fields.containsKey(field)) {
            return;
        }
        String replacement = normalize.apply(fields.get(field));
        if (!Objects.equals(current, replacement)) {
            setter.accept(replacement);
            changes.add(field);
        }
    }

    private static String optionalTitle(String input) {
        if (input == null) {
            return null;
        }
        String normalized = input.strip();
        if (normalized.isEmpty() || normalized.length() > 50 || normalized.indexOf('\0') >= 0) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Thông tin giảng viên phải có từ 1 đến 50 ký tự hợp lệ");
        }
        return normalized;
    }
}
