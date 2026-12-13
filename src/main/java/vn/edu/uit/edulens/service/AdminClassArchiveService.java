package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.dto.response.admin.AdminClassResponse;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.entity.enums.SemesterStatus;
import vn.edu.uit.edulens.entity.enums.SessionStatus;
import vn.edu.uit.edulens.entity.enums.VisibilityOverride;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.AttendanceSessionRepository;
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import vn.edu.uit.edulens.repository.CourseClassRepository;

import java.time.Clock;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AdminClassArchiveService {

    private final CourseClassRepository classes;
    private final ClassMemberRepository members;
    private final AttendanceSessionRepository sessions;
    private final Clock clock;

    @Transactional
    public AdminClassResponse archive(UUID classId) {
        CourseClass course = classes.findForUpdateById(classId)
                .orElseThrow(() -> new AppException(ErrorCode.CLASS_NOT_FOUND));
        if (course.getStatus() != ClassStatus.ARCHIVED) {
            if (sessions.existsByCourseClassIdAndStatus(classId, SessionStatus.OPEN)) {
                throw new AppException(ErrorCode.ATTENDANCE_SESSION_OPEN);
            }
            course.setStatus(ClassStatus.ARCHIVED);
        }
        return AdminClassResponse.from(course, members.countByCourseClassId(classId), clock.instant());
    }

    @Transactional
    public AdminClassResponse restore(UUID classId) {
        CourseClass course = classes.findForUpdateById(classId)
                .orElseThrow(() -> new AppException(ErrorCode.CLASS_NOT_FOUND));
        if (course.getStatus() != ClassStatus.ACTIVE) {
            course.setStatus(ClassStatus.ACTIVE);
        }
        var semester = course.getAcademicSemester();
        if (semester != null && semester.getStatus() == SemesterStatus.ARCHIVED) {
            course.setVisibilityOverride(VisibilityOverride.FORCE_PRIVATE);
        }
        return AdminClassResponse.from(course, members.countByCourseClassId(classId), clock.instant());
    }
}
