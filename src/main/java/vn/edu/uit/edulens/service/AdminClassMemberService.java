package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.entity.enums.UserStatus;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.UserRepository;

import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AdminClassMemberService {
    private final ClassRosterService roster;
    private final UserRepository users;
    private final AdminAuditService audit;

    @Transactional
    public void add(UUID actorId, UUID classId, UUID studentId, boolean allowOverCapacity) {
        var course = roster.lockActiveClass(classId);
        User student = users.findById(studentId).orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
        if (student.getRole() != Role.ROLE_STUDENT || student.getStatus() != UserStatus.ACTIVE) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Vui lòng chọn sinh viên đang hoạt động");
        }
        roster.add(course, student, allowOverCapacity, ErrorCode.INVALID_INPUT);
        audit.record(actorId, "CLASS_MEMBER", classId + "/" + studentId, "ADD_MEMBER", List.of());
    }

    @Transactional
    public void remove(UUID actorId, UUID classId, UUID studentId) {
        roster.remove(roster.lockActiveClass(classId), studentId);
        audit.record(actorId, "CLASS_MEMBER", classId + "/" + studentId, "REMOVE_MEMBER", List.of());
    }
}
