package vn.edu.uit.edulens.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.entity.enums.UserStatus;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.UserRepository;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class AdminClassMemberServiceTest {
    private final CourseClassRepository classes = mock(CourseClassRepository.class);
    private final ClassMemberRepository members = mock(ClassMemberRepository.class);
    private final AttendanceService attendance = mock(AttendanceService.class);
    private final UserRepository users = mock(UserRepository.class);
    private final AdminClassMemberService service =
            new AdminClassMemberService(new ClassRosterService(classes, members, attendance, users), users, mock(AdminAuditService.class));
    private final UUID classId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final CourseClass course = CourseClass.builder().id(classId).build();

    @BeforeEach
    void lockedClassExists() {
        when(classes.findForUpdateById(classId)).thenReturn(Optional.of(course));
    }

    @Test
    void acceptsOnlyActiveStudentAccountsEvenWithOverride() {
        User account = User.builder().id(userId).role(Role.ROLE_STUDENT).status(UserStatus.LOCKED).build();
        when(users.findById(userId)).thenReturn(Optional.of(account));

        assertEquals(ErrorCode.INVALID_INPUT,
                assertThrows(AppException.class, () -> service.add(UUID.randomUUID(), classId, userId, true)).getErrorCode());
        account.setStatus(UserStatus.ACTIVE);
        account.setRole(Role.ROLE_LECTURER);
        assertEquals(ErrorCode.INVALID_INPUT,
                assertThrows(AppException.class, () -> service.add(UUID.randomUUID(), classId, userId, true)).getErrorCode());
        verifyNoInteractions(members, attendance);
    }

    @Test
    void archivedClassRejectsAddAndRemoveBeforeMutatingRoster() {
        course.setStatus(ClassStatus.ARCHIVED);

        assertEquals(ErrorCode.CLASS_ARCHIVED,
                assertThrows(AppException.class, () -> service.add(UUID.randomUUID(), classId, userId, true)).getErrorCode());
        assertEquals(ErrorCode.CLASS_ARCHIVED,
                assertThrows(AppException.class, () -> service.remove(UUID.randomUUID(), classId, userId)).getErrorCode());
        verifyNoInteractions(users, members, attendance);
    }
}
