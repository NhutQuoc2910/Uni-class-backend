package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.dto.request.admin.AdminClassUpsertRequest;
import vn.edu.uit.edulens.dto.response.admin.AdminClassResponse;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.Semester;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.entity.enums.SemesterStatus;
import vn.edu.uit.edulens.entity.enums.VisibilityOverride;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.AssignmentRepository;
import vn.edu.uit.edulens.repository.AttendanceSessionRepository;
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import vn.edu.uit.edulens.repository.ClassScheduleRepository;
import vn.edu.uit.edulens.repository.MaterialRepository;
import vn.edu.uit.edulens.repository.ScheduleExceptionRepository;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.SemesterRepository;
import vn.edu.uit.edulens.repository.UserRepository;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import static vn.edu.uit.edulens.service.AdminAuditService.addChangedField;

@Service
@RequiredArgsConstructor
public class AdminClassManagementService {
    private static final String INVITE_CODE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final String INVITE_CODE_CONSTRAINT = "classes_invite_code_key";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final CourseClassRepository classes;
    private final SemesterRepository semesters;
    private final UserRepository users;
    private final Clock clock;
    private final ClassMemberRepository members;
    private final AssignmentRepository assignments;
    private final MaterialRepository materials;
    private final AttendanceSessionRepository sessions;
    private final ClassScheduleRepository schedules;
    private final ScheduleExceptionRepository scheduleExceptions;
    private final AdminAuditService audit;

    @Transactional
    public AdminClassResponse create(UUID actorId, AdminClassUpsertRequest request) {
        Semester semester = lockSemester(request.semesterId());
        Instant now = clock.instant();
        requireSelectable(semester, now);
        ClassEnrollmentPolicy.validateWindow(semester, request.enrollmentOpenAt(), request.enrollmentCloseAt());
        User lecturer = requireActiveLecturer(request.lecturerId());

        var course = CourseClass.builder()
                .code(request.code().trim()).name(request.name().trim())
                .academicSemester(semester).semester(semester.getName())
                .lecturer(lecturer).room(request.room() == null ? null : request.room().trim())
                .maxStudents(request.maxStudents())
                .enrollmentOpenAt(request.enrollmentOpenAt()).enrollmentCloseAt(request.enrollmentCloseAt())
                .visibilityOverride(request.visibilityOverride() == null ? VisibilityOverride.AUTO : request.visibilityOverride())
                .inviteCode(generateUniqueInviteCode()).createdAt(now).build();
        try {
            var created = classes.saveAndFlush(course);
            audit.record(actorId, "CLASS", created.getId().toString(), "CREATE", List.of());
            return AdminClassResponse.from(created, 0, now);
        } catch (DataIntegrityViolationException ex) {
            if (ex.getCause() instanceof ConstraintViolationException violation
                    && INVITE_CODE_CONSTRAINT.equals(violation.getConstraintName())) {
                throw new AppException(ErrorCode.CLASS_INVITE_CODE_CONFLICT);
            }
            throw ex;
        }
    }

    @Transactional
    public AdminClassResponse update(UUID actorId, UUID classId, AdminClassUpsertRequest request) {
        UUID currentSemesterId = classes.findSemesterIdByClassId(classId)
                .orElseThrow(() -> new AppException(ErrorCode.CLASS_NOT_FOUND));
        UUID destinationId = request.semesterId();
        boolean moving = !currentSemesterId.equals(destinationId);
        // The semester is locked first, including when a concurrent update changes its dates.
        if (moving && currentSemesterId.compareTo(destinationId) < 0) {
            lockSemester(currentSemesterId);
        }
        Semester semester = lockSemester(destinationId);
        if (moving && currentSemesterId.compareTo(destinationId) > 0) {
            lockSemester(currentSemesterId);
        }
        CourseClass course = classes.findForUpdateById(classId)
                .orElseThrow(() -> new AppException(ErrorCode.CLASS_NOT_FOUND));
        if (!currentSemesterId.equals(course.getAcademicSemester().getId())) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Lớp vừa được chuyển học kỳ. Vui lòng tải lại và thử lại");
        }
        if (course.getStatus() == ClassStatus.ARCHIVED) {
            throw new AppException(ErrorCode.CLASS_ARCHIVED);
        }

        Instant now = clock.instant();
        var override = request.visibilityOverride() == null ? course.getVisibilityOverride() : request.visibilityOverride();
        boolean changesWindow = !Objects.equals(course.getEnrollmentOpenAt(), request.enrollmentOpenAt())
                || !Objects.equals(course.getEnrollmentCloseAt(), request.enrollmentCloseAt());
        if (moving || (override == VisibilityOverride.FORCE_PUBLIC && course.getVisibilityOverride() != override)) {
            requireSelectable(semester, now);
        }
        if (moving || changesWindow) {
            // Clearing a custom window on an unconfigured semester leaves the class private.
            if (ClassEnrollmentPolicy.isConfigured(semester)
                    || request.enrollmentOpenAt() != null || request.enrollmentCloseAt() != null) {
                if (!ClassEnrollmentPolicy.isConfigured(semester)) {
                    throw new AppException(ErrorCode.INVALID_INPUT, "Vui lòng xác nhận học kỳ trước khi đổi khung đăng ký");
                }
                ClassEnrollmentPolicy.validateWindow(semester, request.enrollmentOpenAt(), request.enrollmentCloseAt());
            }
        }

        long memberCount = members.countByCourseClassId(classId);
        if (request.maxStudents() != course.getMaxStudents() && request.maxStudents() < memberCount) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Sĩ số tối đa không được nhỏ hơn số sinh viên hiện tại");
        }
        var changed = new ArrayList<String>();
        String code = request.code().trim();
        String name = request.name().trim();
        String room = request.room() == null ? null : request.room().trim();
        addChangedField(changed, "code", course.getCode(), code);
        addChangedField(changed, "name", course.getName(), name);
        addChangedField(changed, "room", course.getRoom(), room);
        addChangedField(changed, "semesterId", currentSemesterId, destinationId);
        addChangedField(changed, "maxStudents", course.getMaxStudents(), request.maxStudents());
        addChangedField(changed, "enrollmentOpenAt", course.getEnrollmentOpenAt(), request.enrollmentOpenAt());
        addChangedField(changed, "enrollmentCloseAt", course.getEnrollmentCloseAt(), request.enrollmentCloseAt());
        addChangedField(changed, "visibilityOverride", course.getVisibilityOverride(), override);
        if (!request.lecturerId().equals(course.getLecturer().getId())) {
            course.setLecturer(requireActiveLecturer(request.lecturerId()));
            changed.add("lecturerId");
        }
        course.setCode(code);
        course.setName(name);
        course.setRoom(room);
        course.setAcademicSemester(semester);
        course.setSemester(semester.getName());
        course.setMaxStudents(request.maxStudents());
        course.setEnrollmentOpenAt(request.enrollmentOpenAt());
        course.setEnrollmentCloseAt(request.enrollmentCloseAt());
        course.setVisibilityOverride(override);
        if (!changed.isEmpty()) {
            audit.record(actorId, "CLASS", classId.toString(), "UPDATE", changed);
        }
        return AdminClassResponse.from(course, memberCount, now);
    }

    @Transactional
    public void delete(UUID actorId, UUID classId) {
        CourseClass course = classes.findForUpdateById(classId)
                .orElseThrow(() -> new AppException(ErrorCode.CLASS_NOT_FOUND));
        if (members.countByCourseClassId(classId) > 0 || assignments.countByCourseClassId(classId) > 0
                || materials.countByCourseClassId(classId) > 0 || sessions.existsByCourseClassId(classId)) {
            throw new AppException(ErrorCode.INVALID_INPUT,
                    "Không thể xóa lớp đã có thành viên hoặc dữ liệu học tập. Vui lòng sử dụng tính năng Lưu trữ lớp.");
        }
        scheduleExceptions.deleteAllForClass(classId);
        schedules.deleteAllByCourseClassId(classId);
        classes.delete(course);
        audit.record(actorId, "CLASS", classId.toString(), "DELETE", List.of());
    }

    private Semester lockSemester(UUID id) {
        return semesters.findForUpdateById(id).orElseThrow(() -> new AppException(ErrorCode.SEMESTER_NOT_FOUND));
    }

    private void requireSelectable(Semester semester, Instant now) {
        if (semester.getStatus() == SemesterStatus.ARCHIVED) {
            throw new AppException(ErrorCode.SEMESTER_ARCHIVED);
        }
        if (!ClassEnrollmentPolicy.isSelectable(semester, now)) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Học kỳ chưa đủ cấu hình hoặc đã đến hạn lưu trữ");
        }
    }

    private User requireActiveLecturer(UUID id) {
        if (users.lockActiveClassAccount(id, Role.ROLE_LECTURER.name()).isEmpty()) {
            if (!users.existsById(id)) {
                throw new AppException(ErrorCode.USER_NOT_FOUND);
            }
            throw new AppException(ErrorCode.INVALID_INPUT, "Vui lòng chọn giảng viên đang hoạt động");
        }
        return users.getReferenceById(id);
    }

    private String generateUniqueInviteCode() {
        for (int attempt = 0; attempt < 10; attempt++) {
            StringBuilder candidate = new StringBuilder(7);
            for (int i = 0; i < 6; i++) {
                if (i == 3) {
                    candidate.append('-');
                }
                candidate.append(INVITE_CODE_CHARS.charAt(RANDOM.nextInt(INVITE_CODE_CHARS.length())));
            }
            String code = candidate.toString();
            if (!classes.existsByInviteCode(code)) {
                return code;
            }
        }
        throw new AppException(ErrorCode.INTERNAL_SERVER_ERROR, "Không thể cấp mã mời cho lớp học");
    }
}
