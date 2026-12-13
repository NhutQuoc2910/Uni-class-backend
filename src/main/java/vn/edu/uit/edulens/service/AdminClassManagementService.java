package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.dto.request.admin.AdminClassUpsertRequest;
import vn.edu.uit.edulens.dto.response.admin.AdminClassResponse;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.entity.enums.SemesterStatus;
import vn.edu.uit.edulens.entity.enums.UserStatus;
import vn.edu.uit.edulens.entity.enums.VisibilityOverride;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.SemesterRepository;
import vn.edu.uit.edulens.repository.UserRepository;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;

@Service
@RequiredArgsConstructor
public class AdminClassManagementService {
    private static final String INVITE_CODE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final CourseClassRepository classes;
    private final SemesterRepository semesters;
    private final UserRepository users;
    private final Clock clock;

    @Transactional
    public AdminClassResponse create(AdminClassUpsertRequest request) {
        var semester = semesters.findForUpdateById(request.semesterId())
                .orElseThrow(() -> new AppException(ErrorCode.SEMESTER_NOT_FOUND));
        Instant now = clock.instant();
        if (semester.getStatus() == SemesterStatus.ARCHIVED) {
            throw new AppException(ErrorCode.SEMESTER_ARCHIVED);
        }
        if (!ClassEnrollmentPolicy.isSelectable(semester, now)) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Học kỳ chưa đủ cấu hình hoặc đã đến hạn lưu trữ");
        }
        ClassEnrollmentPolicy.validateWindow(semester, request.enrollmentOpenAt(), request.enrollmentCloseAt());

        var lecturer = users.findById(request.lecturerId())
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
        if (lecturer.getRole() != Role.ROLE_LECTURER || lecturer.getStatus() != UserStatus.ACTIVE) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Vui lòng chọn giảng viên đang hoạt động");
        }

        var course = CourseClass.builder()
                .code(request.code().trim()).name(request.name().trim())
                .academicSemester(semester).semester(semester.getName())
                .lecturer(lecturer).room(request.room() == null ? null : request.room().trim())
                .maxStudents(request.maxStudents())
                .enrollmentOpenAt(request.enrollmentOpenAt()).enrollmentCloseAt(request.enrollmentCloseAt())
                .visibilityOverride(request.visibilityOverride() == null ? VisibilityOverride.AUTO : request.visibilityOverride())
                .inviteCode(generateUniqueInviteCode()).createdAt(now).build();
        return AdminClassResponse.from(classes.save(course), 0, now);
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
