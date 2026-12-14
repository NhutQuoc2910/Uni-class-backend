package vn.edu.uit.edulens.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.dto.response.admin.AdminAssignmentItem;
import vn.edu.uit.edulens.dto.response.admin.AdminAssignmentStatus;
import vn.edu.uit.edulens.dto.response.admin.AdminAttendanceSessionItem;
import vn.edu.uit.edulens.dto.response.admin.AdminMaterialCategory;
import vn.edu.uit.edulens.dto.response.admin.AdminMaterialItem;
import vn.edu.uit.edulens.dto.response.admin.AdminStudentAbsenceAlertItem;
import vn.edu.uit.edulens.dto.response.admin.LowAttendanceClassSummary;
import vn.edu.uit.edulens.entity.Assignment;
import vn.edu.uit.edulens.entity.AttendanceSession;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.Material;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.entity.enums.SessionStatus;
import vn.edu.uit.edulens.entity.enums.AdminUserLifecycleStatus;
import vn.edu.uit.edulens.entity.enums.UserStatus;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.AssignmentRepository;
import vn.edu.uit.edulens.repository.AttendanceSessionRepository;
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.MaterialRepository;
import vn.edu.uit.edulens.repository.UserRepository;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.stream.Collectors;

@Service
public class AdminExportService {

    static final int DEFAULT_BATCH_SIZE = 500;
    static final int DEFAULT_MAX_EXPORT_ROWS = 10_000;

    private static final DateTimeFormatter FILE_TIMESTAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")
            .withZone(ZoneId.of("Asia/Ho_Chi_Minh"));

    private final UserRepository users;
    private final CourseClassRepository classes;
    private final ClassMemberRepository members;
    private final AttendanceSessionRepository sessions;
    private final AssignmentRepository assignments;
    private final MaterialRepository materials;
    private final AdminUserService userService;
    private final AdminClassQueryService classQueryService;
    private final AdminAttendanceService attendanceService;
    private final AdminAcademicsService academicsService;
    private final Clock clock;
    private final int maxExportRows;

    @Autowired
    public AdminExportService(
            UserRepository users,
            CourseClassRepository classes,
            ClassMemberRepository members,
            AttendanceSessionRepository sessions,
            AssignmentRepository assignments,
            MaterialRepository materials,
            AdminUserService userService,
            AdminClassQueryService classQueryService,
            AdminAttendanceService attendanceService,
            AdminAcademicsService academicsService
    ) {
        this(users, classes, members, sessions, assignments, materials,
                userService, classQueryService, attendanceService, academicsService,
                Clock.system(ZoneId.of("Asia/Ho_Chi_Minh")), DEFAULT_MAX_EXPORT_ROWS);
    }

    AdminExportService(
            UserRepository users,
            CourseClassRepository classes,
            ClassMemberRepository members,
            AttendanceSessionRepository sessions,
            AssignmentRepository assignments,
            MaterialRepository materials,
            AdminUserService userService,
            AdminClassQueryService classQueryService,
            AdminAttendanceService attendanceService,
            AdminAcademicsService academicsService,
            Clock clock,
            int maxExportRows
    ) {
        this.users = users;
        this.classes = classes;
        this.members = members;
        this.sessions = sessions;
        this.assignments = assignments;
        this.materials = materials;
        this.userService = userService;
        this.classQueryService = classQueryService;
        this.attendanceService = attendanceService;
        this.academicsService = academicsService;
        this.clock = clock;
        this.maxExportRows = maxExportRows;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ExportCsvPayload exportUsers(String q, Role role, UserStatus status) {
        return exportUsers(q, role, status, null);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ExportCsvPayload exportUsers(String q, Role role, UserStatus status, AdminUserLifecycleStatus lifecycle) {
        return exportUsersInternal(q, role, status, lifecycle, DEFAULT_BATCH_SIZE, maxExportRows, null);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    ExportCsvPayload exportUsersWithOptions(
            String q, Role role, UserStatus status, int batchSize, int maxRows, Runnable afterFirstBatch
    ) {
        return exportUsersInternal(q, role, status, null, batchSize, maxRows, afterFirstBatch);
    }

    private ExportCsvPayload exportUsersInternal(
            String q, Role role, UserStatus status, AdminUserLifecycleStatus lifecycle, int batchSize, int maxRows, Runnable afterFirstBatch
    ) {
        Instant now = clock.instant();
        Specification<User> spec = userService.buildUserSpec(q, role, status, lifecycle);
        List<User> list = collectInBatches(batchSize, maxRows, afterFirstBatch,
                page -> users.findAll(spec, PageRequest.of(page, batchSize, AdminUserService.USER_SORT)));

        List<String> headers = List.of(
                "Mã người dùng", "Họ và tên", "Email", "MSSV", "MGV", "Vai trò", "Trạng thái"
        );
        List<List<String>> rows = list.stream()
                .map(u -> List.of(
                        AdminCsvWriter.rawText(u.getId() != null ? u.getId().toString() : ""),
                        AdminCsvWriter.formulaSafe(u.getFullName()),
                        AdminCsvWriter.formulaSafe(u.getEmail()),
                        AdminCsvWriter.formulaSafe(AdminClassQueryService.normalizeCode(u.getStudentId())),
                        AdminCsvWriter.formulaSafe(AdminClassQueryService.normalizeCode(u.getLecturerId())),
                        roleLabel(u.getRole()),
                        userStatusLabel(AdminUserLifecycleStatus.from(u))
                ))
                .toList();

        return new ExportCsvPayload(
                AdminCsvWriter.toCsvBytes(headers, rows),
                fileName("users", now),
                rows.size()
        );
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ExportCsvPayload exportClasses(String q, String semester, ClassStatus status) {
        return exportClasses(q, semester, null, status);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ExportCsvPayload exportClasses(String q, String semester, UUID semesterId, ClassStatus status) {
        Instant now = clock.instant();
        Specification<CourseClass> spec = classQueryService.buildClassSpec(q, semester, semesterId, status);
        List<CourseClass> list = collectInBatches(DEFAULT_BATCH_SIZE, maxExportRows, null,
                page -> classes.findAll(spec, PageRequest.of(page, DEFAULT_BATCH_SIZE, AdminClassQueryService.CLASS_SORT)));

        Map<UUID, Long> counts = list.isEmpty()
                ? Map.of()
                : members.countByClassIds(list.stream().map(CourseClass::getId).toList()).stream()
                        .collect(Collectors.toMap(
                                ClassMemberRepository.ClassMemberCount::getClassId,
                                ClassMemberRepository.ClassMemberCount::getMemberCount
                        ));

        List<String> headers = List.of(
                "Mã lớp", "Tên lớp học phần", "Học kỳ", "Giảng viên", "Sĩ số", "Trạng thái"
        );
        List<List<String>> rows = list.stream()
                .map(c -> List.of(
                        AdminCsvWriter.formulaSafe(c.getCode()),
                        AdminCsvWriter.formulaSafe(c.getName()),
                        AdminCsvWriter.formulaSafe(c.getSemester()),
                        AdminCsvWriter.formulaSafe(c.getLecturer() != null ? c.getLecturer().getFullName() : ""),
                        String.valueOf(counts.getOrDefault(c.getId(), 0L)),
                        classStatusLabel(c.getStatus())
                ))
                .toList();

        return new ExportCsvPayload(
                AdminCsvWriter.toCsvBytes(headers, rows),
                fileName("classes", now),
                rows.size()
        );
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ExportCsvPayload exportAttendanceSessions(
            String q, String semester, UUID classId, SessionStatus status
    ) {
        return exportAttendanceSessions(q, semester, null, classId, status);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ExportCsvPayload exportAttendanceSessions(
            String q, String semester, UUID semesterId, UUID classId, SessionStatus status
    ) {
        Instant now = clock.instant();
        Specification<AttendanceSession> spec = attendanceService.buildSessionSpec(q, semester, semesterId, classId, status);
        List<AttendanceSession> raw = collectInBatches(DEFAULT_BATCH_SIZE, maxExportRows, null,
                page -> sessions.findAll(spec, PageRequest.of(page, DEFAULT_BATCH_SIZE)));

        List<AdminAttendanceSessionItem> items = new ArrayList<>(raw.size());
        for (int i = 0; i < raw.size(); i += DEFAULT_BATCH_SIZE) {
            List<AttendanceSession> chunk = raw.subList(i, Math.min(i + DEFAULT_BATCH_SIZE, raw.size()));
            items.addAll(attendanceService.hydrateSessionItems(chunk, now));
        }

        List<String> headers = List.of(
                "Mã lớp", "Tên lớp", "Học kỳ", "Giảng viên", "Trạng thái phiên",
                "Mở lúc", "Đóng lúc", "Mở quá 120 phút", "Có mặt", "Tổng SV hợp lệ", "Tỷ lệ (%)"
        );
        List<List<String>> rows = items.stream()
                .map(s -> List.of(
                        AdminCsvWriter.formulaSafe(s.classCode()),
                        AdminCsvWriter.formulaSafe(s.className()),
                        AdminCsvWriter.formulaSafe(s.semester()),
                        AdminCsvWriter.formulaSafe(s.lecturerName()),
                        sessionStatusLabel(s.status()),
                        AdminCsvWriter.formatInstant(s.createdAt()),
                        AdminCsvWriter.formatInstant(s.closedAt()),
                        s.stale() ? "Có" : "Không",
                        String.valueOf(s.presentCount()),
                        String.valueOf(s.expectedCount()),
                        AdminCsvWriter.formatPercent(s.attendanceRate())
                ))
                .toList();

        return new ExportCsvPayload(
                AdminCsvWriter.toCsvBytes(headers, rows),
                fileName("attendance-sessions", now),
                rows.size()
        );
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ExportCsvPayload exportLowAttendanceClasses(String semester) {
        return exportLowAttendanceClasses(semester, null);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ExportCsvPayload exportLowAttendanceClasses(String semester, UUID semesterId) {
        Instant now = clock.instant();
        List<CourseClass> activeClasses = AdminQuery.findScopedClasses(classes, semester, semesterId).stream()
                .filter(c -> c.getStatus() == ClassStatus.ACTIVE)
                .toList();
        List<LowAttendanceClassSummary> alerts;
        if (activeClasses.isEmpty()) {
            alerts = List.of();
        } else {
            Map<UUID, CourseClass> classMap = activeClasses.stream()
                    .collect(Collectors.toMap(CourseClass::getId, Function.identity()));
            List<UUID> activeClassIds = activeClasses.stream().map(CourseClass::getId).toList();
            alerts = attendanceService.buildLowAttendanceAlerts(
                    sessions.summarizeClosedAttendance(activeClassIds), classMap);
        }
        if (alerts.size() > maxExportRows) {
            throw rowLimitExceeded();
        }

        List<String> headers = List.of(
                "Mã lớp", "Tên lớp", "Giảng viên", "Số phiên đã chốt",
                "Lượt có mặt", "Tổng lượt hợp lệ", "Tỷ lệ có mặt (%)", "Tỷ lệ vắng (%)"
        );
        List<List<String>> rows = alerts.stream()
                .map(c -> List.of(
                        AdminCsvWriter.formulaSafe(c.classCode()),
                        AdminCsvWriter.formulaSafe(c.className()),
                        AdminCsvWriter.formulaSafe(c.lecturerName()),
                        String.valueOf(c.closedSessionCount()),
                        String.valueOf(c.presentCount()),
                        String.valueOf(c.expectedCount()),
                        AdminCsvWriter.formatPercent(c.attendanceRate()),
                        AdminCsvWriter.formatPercent(c.absenceRate())
                ))
                .toList();

        return new ExportCsvPayload(
                AdminCsvWriter.toCsvBytes(headers, rows),
                fileName("attendance-alerts-classes", now),
                rows.size()
        );
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ExportCsvPayload exportHighAbsenceStudents(String q, String semester, UUID classId) {
        return exportHighAbsenceStudents(q, semester, null, classId);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ExportCsvPayload exportHighAbsenceStudents(String q, String semester, UUID semesterId, UUID classId) {
        return exportHighAbsenceStudentsInternal(q, semester, semesterId, classId, DEFAULT_BATCH_SIZE, maxExportRows);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    ExportCsvPayload exportHighAbsenceStudentsWithOptions(
            String q, String semester, UUID classId, int batchSize, int maxRows
    ) {
        return exportHighAbsenceStudentsInternal(q, semester, null, classId, batchSize, maxRows);
    }

    private ExportCsvPayload exportHighAbsenceStudentsInternal(
            String q, String semester, UUID semesterId, UUID classId, int batchSize, int maxRows
    ) {
        Instant now = clock.instant();
        List<UUID> activeClassIds = AdminQuery.findScopedClasses(classes, semester, semesterId).stream()
                .filter(c -> c.getStatus() == ClassStatus.ACTIVE)
                .filter(c -> classId == null || classId.equals(c.getId()))
                .map(CourseClass::getId)
                .toList();

        List<AdminStudentAbsenceAlertItem> items;
        if (activeClassIds.isEmpty()) {
            items = List.of();
        } else {
            String pattern = (q == null || q.isBlank()) ? "" : AdminQuery.likePattern(q);
            List<ClassMemberRepository.HighAbsenceStudentProjection> projections = collectInBatches(
                    batchSize, maxRows, null,
                    page -> members.findHighAbsenceStudents(activeClassIds, pattern, PageRequest.of(page, batchSize))
            );
            items = projections.stream().map(attendanceService::toStudentAbsenceAlertItem).toList();
        }

        List<String> headers = List.of(
                "Họ và tên", "MSSV", "Email", "Mã lớp", "Tên lớp", "Học kỳ",
                "Số buổi có mặt", "Tổng buổi hợp lệ", "Số buổi vắng", "Tỷ lệ vắng (%)"
        );
        List<List<String>> rows = items.stream()
                .map(s -> List.of(
                        AdminCsvWriter.formulaSafe(s.fullName()),
                        AdminCsvWriter.formulaSafe(s.studentCode()),
                        AdminCsvWriter.formulaSafe(s.email()),
                        AdminCsvWriter.formulaSafe(s.classCode()),
                        AdminCsvWriter.formulaSafe(s.className()),
                        AdminCsvWriter.formulaSafe(s.semester()),
                        String.valueOf(s.presentCount()),
                        String.valueOf(s.eligibleSessionCount()),
                        String.valueOf(s.absentCount()),
                        AdminCsvWriter.formatPercent(s.absenceRate())
                ))
                .toList();

        return new ExportCsvPayload(
                AdminCsvWriter.toCsvBytes(headers, rows),
                fileName("attendance-alerts-students", now),
                rows.size()
        );
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ExportCsvPayload exportAssignments(
            String q, String semester, UUID classId, AdminAssignmentStatus status, Boolean hasUngraded
    ) {
        return exportAssignments(q, semester, null, classId, status, hasUngraded);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ExportCsvPayload exportAssignments(
            String q, String semester, UUID semesterId, UUID classId, AdminAssignmentStatus status, Boolean hasUngraded
    ) {
        Instant now = clock.instant();
        Specification<Assignment> spec =
                academicsService.buildAssignmentSpec(q, semester, semesterId, classId, status, hasUngraded, now);
        List<Assignment> raw = collectInBatches(DEFAULT_BATCH_SIZE, maxExportRows, null,
                page -> assignments.findAll(spec, PageRequest.of(page, DEFAULT_BATCH_SIZE, AdminAcademicsService.ASSIGNMENT_SORT)));

        List<AdminAssignmentItem> items = new ArrayList<>(raw.size());
        for (int i = 0; i < raw.size(); i += DEFAULT_BATCH_SIZE) {
            List<Assignment> chunk = raw.subList(i, Math.min(i + DEFAULT_BATCH_SIZE, raw.size()));
            items.addAll(academicsService.hydrateAssignmentItems(chunk, now));
        }

        List<String> headers = List.of(
                "Mã lớp", "Tên lớp", "Học kỳ", "Giảng viên", "Tiêu đề bài tập",
                "Hạn nộp", "Trạng thái", "Sĩ số lớp", "SV đã nộp tệp", "Đúng hạn",
                "Trễ hạn", "Tỷ lệ nộp (%)", "Bài chờ chấm", "Đã chấm trực tiếp",
                "Tỷ lệ chấm (%)", "Điểm trung bình"
        );
        List<List<String>> rows = items.stream()
                .map(a -> List.of(
                        AdminCsvWriter.formulaSafe(a.classCode()),
                        AdminCsvWriter.formulaSafe(a.className()),
                        AdminCsvWriter.formulaSafe(a.semester()),
                        AdminCsvWriter.formulaSafe(a.lecturerName()),
                        AdminCsvWriter.formulaSafe(a.title()),
                        AdminCsvWriter.formatInstant(a.deadline()),
                        assignmentStatusLabel(a.status()),
                        String.valueOf(a.expectedCount()),
                        String.valueOf(a.enrolledSubmittedCount()),
                        String.valueOf(a.onTimeSubmittedCount()),
                        String.valueOf(a.lateSubmittedCount()),
                        AdminCsvWriter.formatPercent(a.submissionRate()),
                        String.valueOf(a.ungradedSubmissionCount()),
                        String.valueOf(a.directGradedCount()),
                        AdminCsvWriter.formatPercent(a.gradingRate()),
                        AdminCsvWriter.formatDecimal(a.averageScore())
                ))
                .toList();

        return new ExportCsvPayload(
                AdminCsvWriter.toCsvBytes(headers, rows),
                fileName("assignments", now),
                rows.size()
        );
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ExportCsvPayload exportMaterials(
            String q, String semester, UUID classId, AdminMaterialCategory category
    ) {
        return exportMaterials(q, semester, null, classId, category);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ExportCsvPayload exportMaterials(
            String q, String semester, UUID semesterId, UUID classId, AdminMaterialCategory category
    ) {
        Instant now = clock.instant();
        Specification<Material> spec = academicsService.buildMaterialSpec(q, semester, semesterId, classId, category);
        List<Material> raw = collectInBatches(DEFAULT_BATCH_SIZE, maxExportRows, null,
                page -> materials.findAll(spec, PageRequest.of(page, DEFAULT_BATCH_SIZE, AdminAcademicsService.MATERIAL_SORT)));
        List<AdminMaterialItem> items = raw.stream().map(academicsService::toMaterialItem).toList();

        List<String> headers = List.of(
                "Mã lớp", "Tên lớp", "Học kỳ", "Giảng viên", "Tiêu đề",
                "Phân loại", "Định dạng", "Ngày đăng", "Liên kết / Nội dung"
        );
        List<List<String>> rows = items.stream()
                .map(m -> {
                    String linkOrContent = m.category() == AdminMaterialCategory.FILE
                            ? AdminCsvWriter.formulaSafe(m.downloadUrl())
                            : AdminCsvWriter.formulaSafe(m.announcementContent());
                    return List.of(
                            AdminCsvWriter.formulaSafe(m.classCode()),
                            AdminCsvWriter.formulaSafe(m.className()),
                            AdminCsvWriter.formulaSafe(m.semester()),
                            AdminCsvWriter.formulaSafe(m.lecturerName()),
                            AdminCsvWriter.formulaSafe(m.title()),
                            materialCategoryLabel(m.category()),
                            AdminCsvWriter.formulaSafe(m.fileType()),
                            AdminCsvWriter.formatInstant(m.createdAt()),
                            linkOrContent
                    );
                })
                .toList();

        return new ExportCsvPayload(
                AdminCsvWriter.toCsvBytes(headers, rows),
                fileName("materials", now),
                rows.size()
        );
    }

    private <T> List<T> collectInBatches(
            int batchSize, int maxRows, Runnable afterFirstBatch, IntFunction<Page<T>> fetchPage
    ) {
        List<T> all = new ArrayList<>();
        int pageIndex = 0;
        while (true) {
            Page<T> slice = fetchPage.apply(pageIndex);
            if (slice.getTotalElements() > maxRows) {
                throw rowLimitExceeded();
            }
            all.addAll(slice.getContent());
            if (all.size() > maxRows) {
                throw rowLimitExceeded();
            }
            if (!slice.hasNext() || slice.getContent().isEmpty()) {
                break;
            }
            if (pageIndex == 0 && afterFirstBatch != null) {
                afterFirstBatch.run();
            }
            pageIndex++;
        }
        return all;
    }

    private static AppException rowLimitExceeded() {
        return new AppException(
                ErrorCode.INVALID_INPUT,
                "Số lượng bản ghi vượt quá giới hạn 10.000 dòng khi xuất CSV. Vui lòng thu hẹp bộ lọc."
        );
    }

    private static String fileName(String resource, Instant now) {
        return "uniclass-" + resource + "-" + FILE_TIMESTAMP.format(now) + ".csv";
    }

    private static String roleLabel(Role role) {
        if (role == null) {
            return "";
        }
        return switch (role) {
            case ROLE_STUDENT -> "Sinh viên";
            case ROLE_LECTURER -> "Giảng viên";
            case ROLE_ADMIN -> "Quản trị viên";
        };
    }

    private static String userStatusLabel(AdminUserLifecycleStatus status) {
        if (status == null) {
            return "";
        }
        return switch (status) {
            case ACTIVE -> "Hoạt động";
            case LOCKED -> "Đã khóa";
            case ARCHIVED -> "Đã lưu trữ";
        };
    }

    private static String classStatusLabel(ClassStatus status) {
        if (status == null) {
            return "";
        }
        return status == ClassStatus.ARCHIVED ? "Đã lưu trữ" : "Đang hoạt động";
    }

    private static String sessionStatusLabel(SessionStatus status) {
        if (status == null) {
            return "";
        }
        return status == SessionStatus.OPEN ? "Đang mở" : "Đã đóng";
    }

    private static String assignmentStatusLabel(AdminAssignmentStatus status) {
        if (status == null) {
            return "";
        }
        return status == AdminAssignmentStatus.OPEN ? "Còn hạn" : "Quá hạn";
    }

    private static String materialCategoryLabel(AdminMaterialCategory category) {
        if (category == null) {
            return "";
        }
        return switch (category) {
            case FILE -> "Tệp học liệu";
            case ANNOUNCEMENT -> "Thông báo";
            case URGENT_ANNOUNCEMENT -> "Thông báo khẩn";
        };
    }

    public record ExportCsvPayload(byte[] bytes, String fileName, int rowCount) {
    }
}
