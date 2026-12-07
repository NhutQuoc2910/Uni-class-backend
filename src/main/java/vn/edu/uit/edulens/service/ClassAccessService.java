package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.ClassMemberRepository;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ClassAccessService {

    private final ClassMemberRepository members;

    public void requireClassRead(CourseClass course, UUID userId, Role role) {
        if (role == Role.ROLE_STUDENT) {
            requireCurrentStudent(course.getId(), userId);
        } else if (role == Role.ROLE_LECTURER) {
            requireLecturer(course, userId);
        } else {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
    }

    public void requireCurrentStudent(UUID classId, UUID studentId) {
        if (!isCurrentStudent(classId, studentId)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
    }

    public boolean isCurrentStudent(UUID classId, UUID studentId) {
        return studentId != null && members.existsByCourseClassIdAndStudentId(classId, studentId);
    }

    public void requireLecturer(CourseClass course, UUID lecturerId) {
        if (!isLecturer(course, lecturerId)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
    }

    public boolean isLecturer(CourseClass course, UUID lecturerId) {
        return lecturerId != null && course.getLecturer() != null && lecturerId.equals(course.getLecturer().getId());
    }
}
