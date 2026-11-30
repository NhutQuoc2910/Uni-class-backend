package vn.edu.uit.edulens.service;

import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.dto.response.admin.AdminPageResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminUserDetailResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminUserResponse;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.entity.enums.UserStatus;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.UserRepository;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AdminUserService {

    private static final List<Role> MANAGED_ROLES = List.of(Role.ROLE_STUDENT, Role.ROLE_LECTURER);
    static final Sort USER_SORT = Sort.by("fullName", "id");

    private final UserRepository users;
    private final ClassMemberRepository classMembers;
    private final CourseClassRepository courseClasses;

    @Transactional(readOnly = true)
    public AdminPageResponse<AdminUserResponse> listUsers(String q, Role role, UserStatus status, int page, int size) {
        return AdminPageResponse.from(users.findAll(buildUserSpec(q, role, status), AdminQuery.page(page, size, "fullName"))
                .map(AdminUserResponse::from));
    }

    Specification<User> buildUserSpec(String q, Role role, UserStatus status) {
        if (role != null && !MANAGED_ROLES.contains(role)) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Vai trò tài khoản không hợp lệ");
        }

        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(root.get("role").in(role == null ? MANAGED_ROLES : List.of(role)));
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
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
        long enrolledClassCount = user.getRole() == Role.ROLE_STUDENT ? classMembers.countByStudentId(id) : 0L;
        long teachingClassCount = user.getRole() == Role.ROLE_LECTURER ? courseClasses.countByLecturerId(id) : 0L;
        return AdminUserDetailResponse.from(user, enrolledClassCount, teachingClassCount);
    }

    @Transactional
    public AdminUserResponse updateStatus(UUID id, UserStatus status) {
        User user = users.findById(id).orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
        if (!MANAGED_ROLES.contains(user.getRole())) {
            throw new AppException(ErrorCode.FORBIDDEN, "Chỉ có thể đổi trạng thái sinh viên và giảng viên");
        }
        user.setStatus(status);
        return AdminUserResponse.from(user);
    }
}
