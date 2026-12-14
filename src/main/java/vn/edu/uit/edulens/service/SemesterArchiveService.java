package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.dto.response.admin.AdminSemesterArchiveResponse;
import vn.edu.uit.edulens.entity.AttendanceSession;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.Semester;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.entity.enums.SemesterStatus;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.AttendanceSessionRepository;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.SemesterRepository;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class SemesterArchiveService {
    private static final AdminSemesterArchiveResponse NO_CHANGES = new AdminSemesterArchiveResponse(0, 0);

    private final SemesterRepository semesters;
    private final CourseClassRepository classes;
    private final AttendanceSessionRepository sessions;
    private final AttendanceService attendance;
    private final Clock clock;
    private final AdminAuditService audit;

    @Transactional
    public AdminSemesterArchiveResponse archiveNow(UUID actorId, UUID id) {
        Semester semester = semesters.findForUpdateById(id)
                .orElseThrow(() -> new AppException(ErrorCode.SEMESTER_NOT_FOUND));
        if (semester.getStatus() == SemesterStatus.ARCHIVED) {
            return NO_CHANGES;
        }
        var result = archiveLocked(semester);
        audit.record(actorId, "SEMESTER", id.toString(), "ARCHIVE", List.of("status", "archivedAt"));
        return result;
    }

    @Transactional
    public AdminSemesterArchiveResponse archiveIfDue(UUID id) {
        var candidate = semesters.findForUpdateById(id);
        if (candidate.isEmpty()) {
            return NO_CHANGES;
        }
        var semester = candidate.get();
        if (semester.getStatus() == SemesterStatus.ARCHIVED || !ClassEnrollmentPolicy.isConfigured(semester)
                || clock.instant().isBefore(semester.getAutoArchiveAt())) {
            return NO_CHANGES;
        }
        return archiveLocked(semester);
    }

    private AdminSemesterArchiveResponse archiveLocked(Semester semester) {
        var courses = classes.findForUpdateBySemesterId(semester.getId());
        var classIds = courses.stream().map(CourseClass::getId).toList();
        List<AttendanceSession> openSessions = classIds.isEmpty() ? List.of()
                : sessions.findOpenForArchive(classIds);
        Instant archivedAt = clock.instant();
        for (var session : openSessions) {
            attendance.closeLockedSession(session, archivedAt);
        }

        long archivedClasses = 0;
        for (CourseClass course : courses) {
            if (course.getStatus() == ClassStatus.ACTIVE) {
                course.setStatus(ClassStatus.ARCHIVED);
                archivedClasses++;
            }
        }
        semester.setStatus(SemesterStatus.ARCHIVED);
        semester.setArchivedAt(archivedAt);
        semester.setUpdatedAt(archivedAt);
        return new AdminSemesterArchiveResponse(archivedClasses, openSessions.size());
    }
}
