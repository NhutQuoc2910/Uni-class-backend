package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import vn.edu.uit.edulens.entity.ClassMember;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.UserRepository;

import java.util.UUID;

@Service
@RequiredArgsConstructor
class ClassRosterService {
    private final CourseClassRepository classes;
    private final ClassMemberRepository members;
    private final AttendanceService attendance;
    private final UserRepository users;

    @org.springframework.beans.factory.annotation.Autowired
    private NotificationService notificationService;

    CourseClass lockActiveClass(UUID classId) {
        CourseClass course = lockClass(classId);
        requireActive(course);
        return course;
    }

    CourseClass lockClass(UUID classId) {
        return classes.findForUpdateById(classId)
                .orElseThrow(() -> new AppException(ErrorCode.CLASS_NOT_FOUND));
    }

    void requireActive(CourseClass course) {
        if (course.getStatus() != ClassStatus.ACTIVE) {
            throw new AppException(ErrorCode.CLASS_ARCHIVED);
        }
    }

    // The enclosing transaction holds the class lock through the roster change.
    void add(CourseClass course, User student, boolean allowOverCapacity, ErrorCode inactiveStudent) {
        if (users.lockActiveClassAccount(student.getId(), Role.ROLE_STUDENT.name()).isEmpty()) {
            throw new AppException(inactiveStudent, "Không thể thêm sinh viên không hoạt động");
        }
        UUID classId = course.getId();
        if (members.existsByCourseClassIdAndStudentId(classId, student.getId())) {
            throw new AppException(ErrorCode.ALREADY_ENROLLED);
        }
        if (!allowOverCapacity && members.countByCourseClassId(classId) >= course.getMaxStudents()) {
            throw new AppException(ErrorCode.CLASS_FULL);
        }
        var change = attendance.lockSessionsForRosterChange(classId);
        ClassMember membership = members.save(ClassMember.builder().courseClass(course).student(student)
                .joinedAt(change.effectiveAt()).build());
        attendance.clearWithdrawalAbsencesForReenrollment(change, student.getId());
        attendance.publishRosterChange(change);
        if (notificationService != null) {
            notificationService.notifyUser(student.getEmail(), classId,
                    "Bạn được thêm vào lớp: " + course.getName(),
                    "Bạn đã được ghi danh vào lớp " + course.getCode() + ".",
                    java.util.Map.of("type", "CLASS_JOINED", "membershipId", membership.getId().toString()));
        }
    }

    void remove(CourseClass course, UUID studentId) {
        remove(course, studentId, false);
    }

    void withdraw(CourseClass course, UUID studentId) {
        remove(course, studentId, true);
    }

    private void remove(CourseClass course, UUID studentId, boolean withdrawing) {
        UUID classId = course.getId();
        ClassMember membership = members.findByCourseClassIdAndStudentId(classId, studentId)
                .orElseThrow(() -> new AppException(ErrorCode.MEMBER_NOT_FOUND));
        var change = attendance.lockSessionsForRosterChange(classId);
        if (withdrawing) {
            attendance.preserveWithdrawalAttendance(change, membership);
        }
        members.delete(membership);
        attendance.publishRosterChange(change);
    }
}
