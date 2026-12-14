package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.dto.response.admin.AdminClassResponse;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.entity.enums.SemesterStatus;
import vn.edu.uit.edulens.entity.enums.SessionStatus;
import vn.edu.uit.edulens.entity.enums.VisibilityOverride;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.AttendanceSessionRepository;
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.UserRepository;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AdminClassArchiveService {

    private final CourseClassRepository classes;
    private final ClassMemberRepository members;
    private final AttendanceSessionRepository sessions;
    private final Clock clock;
    private final UserRepository users;
    private final AdminAuditService audit;

    @Transactional
    public AdminClassResponse archive(UUID actorId, UUID classId) {
        CourseClass course = classes.findForUpdateById(classId)
                .orElseThrow(() -> new AppException(ErrorCode.CLASS_NOT_FOUND));
        if (course.getStatus() != ClassStatus.ARCHIVED) {
            if (sessions.existsByCourseClassIdAndStatus(classId, SessionStatus.OPEN)) {
                throw new AppException(ErrorCode.ATTENDANCE_SESSION_OPEN);
            }
            course.setStatus(ClassStatus.ARCHIVED);
            audit.record(actorId, "CLASS", classId.toString(), "ARCHIVE", List.of("status"));
        }
        return AdminClassResponse.from(course, members.countByCourseClassId(classId), clock.instant());
    }

    @Transactional
    public AdminClassResponse restore(UUID actorId, UUID classId, UUID replacementId) {
        CourseClass course = classes.findForUpdateById(classId)
                .orElseThrow(() -> new AppException(ErrorCode.CLASS_NOT_FOUND));
        if (course.getStatus() == ClassStatus.ARCHIVED) {
            var changed = new ArrayList<String>();
            UUID currentId = course.getLecturer() == null ? null : course.getLecturer().getId();
            if (replacementId == null) {
                if (currentId == null || users.lockUnarchivedLecturer(currentId).isEmpty()) {
                    throw new AppException(ErrorCode.ARCHIVED_LECTURER_REQUIRES_REPLACEMENT);
                }
            } else {
                users.lockActiveClassAccount(replacementId, Role.ROLE_LECTURER.name())
                        .orElseThrow(() -> new AppException(ErrorCode.INVALID_INPUT, "Vui lòng chọn giảng viên đang hoạt động"));
                if (!replacementId.equals(currentId)) {
                    course.setLecturer(users.getReferenceById(replacementId));
                    changed.add("lecturerId");
                }
            }
            course.setStatus(ClassStatus.ACTIVE);
            changed.add("status");
            var semester = course.getAcademicSemester();
            if (semester != null && semester.getStatus() == SemesterStatus.ARCHIVED
                    && course.getVisibilityOverride() != VisibilityOverride.FORCE_PRIVATE) {
                course.setVisibilityOverride(VisibilityOverride.FORCE_PRIVATE);
                changed.add("visibilityOverride");
            }
            audit.record(actorId, "CLASS", classId.toString(), "RESTORE", changed);
        }
        return AdminClassResponse.from(course, members.countByCourseClassId(classId), clock.instant());
    }
}
