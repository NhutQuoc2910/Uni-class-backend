package vn.edu.uit.edulens.service;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import vn.edu.uit.edulens.dto.response.admin.AdminUserDetailResponse;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.entity.enums.UserStatus;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.UserRepository;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminUserServiceTest {

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void listUsersSearchPredicateIncludesLecturerId() {
        UserRepository users = mock(UserRepository.class);
        ClassMemberRepository classMembers = mock(ClassMemberRepository.class);
        CourseClassRepository courseClasses = mock(CourseClassRepository.class);
        when(users.findAll(any(Specification.class), any(Pageable.class))).thenReturn(Page.empty());

        AdminUserService service = new AdminUserService(users, classMembers, courseClasses, mock(AdminAuditService.class), java.time.Clock.systemUTC(), null, null, null);
        service.listUsers(" GV009 ", null, null, 0, 20);

        ArgumentCaptor<Specification<User>> specCaptor = ArgumentCaptor.forClass(Specification.class);
        verify(users).findAll(specCaptor.capture(), any(Pageable.class));

        Root root = mock(Root.class);
        CriteriaQuery query = mock(CriteriaQuery.class);
        CriteriaBuilder cb = mock(CriteriaBuilder.class);
        Path rolePath = mock(Path.class);
        Path fullNamePath = mock(Path.class);
        Path emailPath = mock(Path.class);
        Path studentIdPath = mock(Path.class);
        Path lecturerIdPath = mock(Path.class);
        Expression lowerExpr = mock(Expression.class);
        Predicate predicate = mock(Predicate.class);

        when(root.get("role")).thenReturn(rolePath);
        when(rolePath.in(any(java.util.Collection.class))).thenReturn(predicate);
        when(root.get("fullName")).thenReturn(fullNamePath);
        when(root.get("email")).thenReturn(emailPath);
        when(root.get("studentId")).thenReturn(studentIdPath);
        when(root.get("lecturerId")).thenReturn(lecturerIdPath);
        when(cb.lower(any(Expression.class))).thenReturn(lowerExpr);
        when(cb.like(eq(lowerExpr), eq("%gv009%"), eq('!'))).thenReturn(predicate);
        when(cb.or(any(Predicate[].class))).thenReturn(predicate);
        when(cb.and(any(Predicate[].class))).thenReturn(predicate);

        specCaptor.getValue().toPredicate(root, query, cb);

        verify(root).get("lecturerId");
        verify(cb).lower(lecturerIdPath);
    }

    @Test
    void getUserDetailReturnsProfileAndRejectsAdmin() {
        UserRepository users = mock(UserRepository.class);
        ClassMemberRepository classMembers = mock(ClassMemberRepository.class);
        CourseClassRepository courseClasses = mock(CourseClassRepository.class);

        UUID lecturerUuid = UUID.randomUUID();
        User lecturer = User.builder()
                .id(lecturerUuid)
                .fullName("Nguyễn Minh An")
                .email("an@uniclass.app")
                .phone("0901234567")
                .role(Role.ROLE_LECTURER)
                .status(UserStatus.ACTIVE)
                .lecturerId("GV009")
                .faculty("Công nghệ Phần mềm")
                .educationProgram("Chính quy")
                .academicDegree("Tiến sĩ")
                .academicRank("Phó Giáo sư")
                .position("Trưởng bộ môn")
                .createdAt(Instant.parse("2026-09-01T00:00:00Z"))
                .build();
        UUID adminUuid = UUID.randomUUID();
        User admin = User.builder().id(adminUuid).role(Role.ROLE_ADMIN).build();

        when(users.findById(lecturerUuid)).thenReturn(Optional.of(lecturer));
        when(users.findById(adminUuid)).thenReturn(Optional.of(admin));
        when(courseClasses.countByLecturerId(lecturerUuid)).thenReturn(4L);

        AdminUserService service = new AdminUserService(users, classMembers, courseClasses, mock(AdminAuditService.class), java.time.Clock.systemUTC(), null, null, null);
        AdminUserDetailResponse detail = service.getUserDetail(lecturerUuid);

        assertThat(detail.id()).isEqualTo(lecturerUuid);
        assertThat(detail.lecturerId()).isEqualTo("GV009");
        assertThat(detail.teachingClassCount()).isEqualTo(4L);
        assertThat(detail.enrolledClassCount()).isZero();
        assertThat(detail.academicRank()).isEqualTo("Phó Giáo sư");

        assertThatThrownBy(() -> service.getUserDetail(adminUuid))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.USER_NOT_FOUND);
    }
}
