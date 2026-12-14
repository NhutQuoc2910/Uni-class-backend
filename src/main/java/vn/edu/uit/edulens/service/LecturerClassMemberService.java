package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.entity.enums.UserStatus;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.UserRepository;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class LecturerClassMemberService {
    private final ClassRosterService roster;
    private final ClassAccessService access;
    private final UserRepository users;

    @Transactional
    public void addStudent(UUID classId, UUID lecturerId, String studentCode) {
        var course = roster.lockClass(classId);
        access.requireLecturer(course, lecturerId);
        roster.requireActive(course);
        var student = users.findByStudentIdAndRoleAndStatus(studentCode, Role.ROLE_STUDENT, UserStatus.ACTIVE)
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND, "Không tìm thấy sinh viên đang hoạt động với MSSV này"));
        roster.add(course, student, false, ErrorCode.USER_NOT_FOUND);
    }
}
