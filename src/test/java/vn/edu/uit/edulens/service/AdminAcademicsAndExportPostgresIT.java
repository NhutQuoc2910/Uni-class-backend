package vn.edu.uit.edulens.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.uit.edulens.dto.request.admin.AdminSemesterRequest;
import vn.edu.uit.edulens.dto.response.admin.AdminAcademicsSummaryResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminAssignmentDetailResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminAssignmentStatus;
import vn.edu.uit.edulens.dto.response.admin.AdminMaterialCategory;
import vn.edu.uit.edulens.dto.response.admin.AdminOverviewResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminStudentAbsenceAlertItem;
import vn.edu.uit.edulens.dto.response.admin.AdminSubmissionState;
import vn.edu.uit.edulens.entity.Assignment;
import vn.edu.uit.edulens.entity.AttendanceRecord;
import vn.edu.uit.edulens.entity.AttendanceSession;
import vn.edu.uit.edulens.entity.ClassMember;
import vn.edu.uit.edulens.entity.ClassSchedule;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.Material;
import vn.edu.uit.edulens.entity.Submission;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.AttendanceStatus;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.entity.enums.SessionStatus;
import vn.edu.uit.edulens.entity.enums.UserStatus;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.AssignmentRepository;
import vn.edu.uit.edulens.repository.AttendanceRecordRepository;
import vn.edu.uit.edulens.repository.AttendanceSessionRepository;
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import vn.edu.uit.edulens.repository.ClassScheduleRepository;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.MaterialRepository;
import vn.edu.uit.edulens.repository.SubmissionRepository;
import vn.edu.uit.edulens.repository.UserRepository;

import vn.edu.uit.edulens.repository.SemesterRepository;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.jpa.hibernate.ddl-auto=validate",

        "app.demo.seed-enabled=false"
})
@AutoConfigureMockMvc
class AdminAcademicsAndExportPostgresIT {

    @DynamicPropertySource
    static void useDisposableDatabase(DynamicPropertyRegistry registry) {
        String url = System.getenv("ADMIN_TEST_DB_URL");
        if (url == null || !url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/uniclass_admin_test")) {
            throw new IllegalStateException("Use the disposable localhost database uniclass_admin_test");
        }
        registry.add("app.lifecycle.scheduler-enabled", () -> false);
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", () -> System.getenv("ADMIN_TEST_DB_USERNAME"));
        registry.add("spring.datasource.password", () -> System.getenv("ADMIN_TEST_DB_PASSWORD"));
    }

    @Autowired private MockMvc mvc;
    @Autowired private SemesterRepository semesters;
    @Autowired private SemesterService semesterService;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TransactionTemplate transactions;
    @Autowired private AdminOverviewService overviewService;
    @Autowired private AdminAcademicsService academicsService;
    @Autowired private AdminAttendanceService attendanceService;
    @Autowired private AdminExportService exportService;
    @Autowired private UserRepository users;
    @Autowired private CourseClassRepository classes;
    @Autowired private ClassMemberRepository members;
    @Autowired private AttendanceSessionRepository sessions;
    @Autowired private ClassScheduleRepository schedules;
    @Autowired private AttendanceRecordRepository records;
    @Autowired private AssignmentRepository assignments;
    @Autowired private MaterialRepository materials;
    @Autowired private SubmissionRepository submissions;

    @MockBean private SimpMessagingTemplate messagingTemplate;

    @BeforeEach
    void cleanDatabase() {
        transactions.executeWithoutResult(status -> {
            for (String table : java.util.List.of(
                    "attendance_records", "attendance_sessions", "submissions", "assignments",
                    "materials", "class_members", "schedule_exceptions", "class_schedules",
                    "classes", "stored_files", "users")) {
                jdbc.execute("DELETE FROM " + table);
            }
        });
    }

    @Test
    void summaryMatchesOverviewAcrossAllAndSemesterAndFiltersByClassId() {
        User lecturer = saveUser("GV Trần Lan", "gv.lan@uit.vn", null, "GV9303001", Role.ROLE_LECTURER);
        User s1 = saveUser("Nguyễn Văn A", "sv.a@uit.vn", "SV9306501", null, Role.ROLE_STUDENT);
        User s2 = saveUser("Lê Thị B", "sv.b@uit.vn", "SV9306502", null, Role.ROLE_STUDENT);
        User dropped = saveUser("Phạm Văn C", "sv.c@uit.vn", "SV9306503", null, Role.ROLE_STUDENT);

        CourseClass hk1Cls = saveClass("NT118", "Lập trình Mobile", "2026-2027 HK1", lecturer, ClassStatus.ACTIVE);
        CourseClass hk2Cls = saveClass("SE104", "Nhập môn CNPM", "2026-2027 HK2", lecturer, ClassStatus.ACTIVE);

        saveMember(hk1Cls, s1, Instant.now().minus(30, ChronoUnit.DAYS));
        saveMember(hk1Cls, s2, Instant.now().minus(30, ChronoUnit.DAYS));
        saveMember(hk2Cls, s1, Instant.now().minus(30, ChronoUnit.DAYS));

        Instant now = Instant.now();
        Assignment aOpen = saveAssignment(hk1Cls, "Lab 1", now.plus(3, ChronoUnit.DAYS), "https://drive.google.com/file/d/lab1");
        Assignment aOverdue = saveAssignment(hk1Cls, "Lab 2", now.minus(2, ChronoUnit.DAYS), "javascript:alert(1)");
        saveAssignment(hk2Cls, "Lab HK2", now.plus(5, ChronoUnit.DAYS), null);

        saveSubmission(aOpen, s1, "/api/v1/storage/files/submissions/lab1-a.pdf", now.minus(1, ChronoUnit.HOURS), 9.0, "Tốt");
        saveSubmission(aOpen, s2, "graded-by-lecturer", now, 8.0, "Chấm miệng");
        saveSubmission(aOpen, dropped, "/api/v1/storage/files/submissions/lab1-c.pdf", now.plus(4, ChronoUnit.DAYS), null, null);
        saveSubmission(aOverdue, s1, "/api/v1/storage/files/submissions/lab2-a.pdf", now.minus(1, ChronoUnit.DAYS), 7.5, null);

        saveMaterial(hk1Cls, "Slide 1", "/api/v1/storage/files/materials/slide1.pdf", "PDF");
        saveMaterial(hk1Cls, "Thông báo nghỉ", "Nghỉ học thứ 4", "ANNOUNCEMENT");
        saveMaterial(hk1Cls, "Khẩn", "Đổi phòng B2.12", "urgent_announcement");
        saveMaterial(hk2Cls, "Đề cương", "https://uit.edu.vn/syllabus.pdf", "DOCX");

        AdminAcademicsSummaryResponse allAcademics = academicsService.getSummary(null, null);
        AdminOverviewResponse allOverview = overviewService.getOverview(null);
        assertThat(allAcademics.assignmentCount()).isEqualTo(allOverview.assignmentCount());
        assertThat(allAcademics.materialCount()).isEqualTo(allOverview.materialCount());
        assertThat(allAcademics.actualSubmissionCount()).isEqualTo(allOverview.submissionCount());
        assertThat(allAcademics.enrolledSubmittedCount()).isEqualTo(allOverview.enrolledSubmittedCount());
        assertThat(allAcademics.onTimeSubmittedCount()).isEqualTo(allOverview.onTimeSubmittedCount());
        assertThat(allAcademics.lateSubmittedCount()).isEqualTo(allOverview.lateSubmittedCount());
        assertThat(allAcademics.submissionRate()).isEqualTo(allOverview.submissionRate());
        assertThat(allAcademics.gradedFileSubmissionCount()).isEqualTo(allOverview.gradedFileSubmissionCount());
        assertThat(allAcademics.ungradedSubmissionCount()).isEqualTo(allOverview.ungradedSubmissionCount());
        assertThat(allAcademics.directGradedCount()).isEqualTo(allOverview.directGradedCount());
        assertThat(allAcademics.gradingRate()).isEqualTo(allOverview.gradingRate());
        assertThat(allAcademics.fileMaterialCount()).isEqualTo(2L);
        assertThat(allAcademics.announcementCount()).isEqualTo(2L);
        assertThat(allAcademics.urgentAnnouncementCount()).isEqualTo(1L);

        AdminAcademicsSummaryResponse hk1Academics = academicsService.getSummary("2026-2027 HK1", null);
        AdminOverviewResponse hk1Overview = overviewService.getOverview("2026-2027 HK1");
        assertThat(hk1Academics.assignmentCount()).isEqualTo(hk1Overview.assignmentCount());
        assertThat(hk1Academics.submissionRate()).isEqualTo(hk1Overview.submissionRate());
        assertThat(hk1Academics.gradingRate()).isEqualTo(hk1Overview.gradingRate());

        AdminAcademicsSummaryResponse hk2Scoped = academicsService.getSummary(null, hk2Cls.getId());
        assertThat(hk2Scoped.assignmentCount()).isEqualTo(1L);
        assertThat(hk2Scoped.materialCount()).isEqualTo(1L);
        assertThat(hk2Scoped.fileMaterialCount()).isEqualTo(1L);
        assertThat(hk2Scoped.announcementCount()).isZero();

        var ungradedPage = academicsService.listAssignments(null, null, hk1Cls.getId(), null, true, 0, 20);
        assertThat(ungradedPage.items()).extracting("id").containsExactly(aOpen.getId());

        AdminAssignmentDetailResponse detail = academicsService.getAssignmentDetail(aOpen.getId());
        assertThat(detail.attachmentUrl()).isEqualTo("https://drive.google.com/file/d/lab1");
        assertThat(detail.attachmentExternalLink()).isTrue();
        assertThat(detail.submissions()).hasSize(3);
        assertThat(detail.submissions().stream().filter(s -> !s.enrolled()).findFirst().orElseThrow().submissionState())
                .isEqualTo(AdminSubmissionState.LATE);

        var filePage = academicsService.listMaterials(null, null, null, AdminMaterialCategory.FILE, 0, 20);
        assertThat(filePage.items()).hasSize(2);
        var externalDoc = filePage.items().stream().filter(m -> m.title().equals("Đề cương")).findFirst().orElseThrow();
        assertThat(externalDoc.externalLink()).isTrue();
        var internalSlide = filePage.items().stream().filter(m -> m.title().equals("Slide 1")).findFirst().orElseThrow();
        assertThat(internalSlide.externalLink()).isFalse();
    }

    @Test
    void exportHighAbsenceStudentsOver500RowsWithDeterministicOrderAndNoDuplicates() {
        User lecturer = saveUser("GV Điểm Danh", "gv.dd@uit.vn", null, "GV9303010", Role.ROLE_LECTURER);
        CourseClass cls = saveClass("IT001", "Nhập môn lập trình", "2026-2027 HK1", lecturer, ClassStatus.ACTIVE);

        Instant joinedAt = Instant.parse("2026-09-01T00:00:00Z");
        Instant sessionTime = Instant.parse("2026-09-10T01:00:00Z");
        AttendanceSession closed = closedScheduledLesson(cls, sessionTime);

        transactions.executeWithoutResult(status -> {
            List<User> batchUsers = new ArrayList<>(501);
            for (int i = 0; i < 501; i++) {
                String padded = String.format(java.util.Locale.ROOT, "%03d", i);
                batchUsers.add(User.builder()
                        .fullName("Nguyễn Trùng Tên")
                        .email("sv" + padded + "@uit.vn")
                        .studentId("SV9306" + padded)
                        .academicUnitKey("major-information-systems")
                        .academicIssueYear(2093)
                        .passwordHash("hash")
                        .role(Role.ROLE_STUDENT)
                        .status(UserStatus.ACTIVE)
                        .build());
            }
            List<User> savedUsers = users.saveAll(batchUsers);
            List<ClassMember> batchMembers = new ArrayList<>(501);
            List<AttendanceRecord> marks = new ArrayList<>(501);
            for (User st : savedUsers) {
                batchMembers.add(ClassMember.builder()
                        .courseClass(cls)
                        .student(st)
                        .joinedAt(joinedAt)
                        .build());
                marks.add(AttendanceRecord.builder().student(st).session(closed)
                        .status(AttendanceStatus.ABSENT).scannedAt(closed.getClosedAt()).build());
            }
            members.saveAll(batchMembers);
            records.saveAll(marks);
        });

        AdminExportService.ExportCsvPayload csv = exportService.exportHighAbsenceStudents(null, null, null);
        assertThat(csv.rowCount()).isEqualTo(501);
        assertThat(csv.bytes()[0]).isEqualTo((byte) 0xEF);
        assertThat(csv.bytes()[1]).isEqualTo((byte) 0xBB);
        assertThat(csv.bytes()[2]).isEqualTo((byte) 0xBF);

        List<String> csvEmails = parseCsvLines(csv.bytes()).stream()
                .skip(1)
                .map(cols -> cols[2])
                .toList();
        assertThat(csvEmails).hasSize(501);
        assertThat(new HashSet<>(csvEmails)).hasSize(501);

        List<String> tableEmails = new ArrayList<>(501);
        for (int p = 0; p <= 25; p++) {
            List<AdminStudentAbsenceAlertItem> pageItems =
                    attendanceService.listHighAbsenceStudents(null, null, null, p, 20).items();
            pageItems.stream().map(AdminStudentAbsenceAlertItem::email).forEach(tableEmails::add);
        }
        assertThat(csvEmails).containsExactlyElementsOf(tableEmails);
        assertThat(parseCsvLines(csv.bytes()).get(1)[1]).matches("SV9306[0-9]{3}");
    }

    @Test
    void exportUsersUsesRepeatableReadSnapshotAcrossTwoTransactionsAndEnforcesRowCapBoundary() throws Exception {
        saveUser("Admin Hệ Thống", "admin@uit.vn", null, null, Role.ROLE_ADMIN);
        User sv1 = saveUser("SV 01", "sv1@uit.vn", "SV9306001", null, Role.ROLE_STUDENT);
        saveUser("SV 02", "sv2@uit.vn", "SV9306002", null, Role.ROLE_STUDENT);
        User sv3 = saveUser("SV 03", "sv3@uit.vn", "SV9306003", null, Role.ROLE_STUDENT);
        saveUser("SV 04", "sv4@uit.vn", "SV9306004", null, Role.ROLE_STUDENT);

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            AdminExportService.ExportCsvPayload snapshotCsv = exportService.exportUsersWithOptions(
                    null, null, null, 2, 100,
                    () -> {
                        Future<?> f = pool.submit(() -> transactions.executeWithoutResult(status -> {
                            User target = users.findById(sv3.getId()).orElseThrow();
                            target.setFullName("SV 03 ĐÃ ĐỔI SAU KHI XUẤT");
                            users.saveAndFlush(target);
                            users.saveAndFlush(User.builder()
                                    .fullName("SV 05 MỚI THÊM")
                                    .email("sv5@uit.vn")
                                    .studentId("SV9306005")
                                    .academicUnitKey("major-information-systems")
                                    .academicIssueYear(2093)
                                    .passwordHash("hash")
                                    .role(Role.ROLE_STUDENT)
                                    .status(UserStatus.ACTIVE)
                                    .build());
                        }));
                        try {
                            f.get(10, TimeUnit.SECONDS);
                        } catch (Exception e) {
                            throw new RuntimeException(e);
                        }
                    }
            );

            assertThat(snapshotCsv.rowCount()).isEqualTo(4);
            String csvText = new String(snapshotCsv.bytes(), 3, snapshotCsv.bytes().length - 3, StandardCharsets.UTF_8);
            assertThat(csvText).contains("SV 03");
            assertThat(csvText).doesNotContain("SV 03 ĐÃ ĐỔI SAU KHI XUẤT");
            assertThat(csvText).doesNotContain("SV 05 MỚI THÊM");
            assertThat(csvText).doesNotContain("Admin Hệ Thống");
            assertThat(csvText).contains("SV9306001");
        } finally {
            pool.shutdownNow();
        }

        // Now DB has 5 managed users (sv1..sv5) + 1 admin: test N (=5) allowed vs N-1 (=4 -> 5 rows > 4 limit) rejected
        AdminExportService.ExportCsvPayload exactAllowed =
                exportService.exportUsersWithOptions(null, null, null, 2, 5, null);
        assertThat(exactAllowed.rowCount()).isEqualTo(5);

        AppException overLimit = assertThrows(AppException.class,
                () -> exportService.exportUsersWithOptions(null, null, null, 2, 4, null));
        assertThat(overLimit.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT);
    }

    @Test
    void remainingExportsMatchUiOrderingAndNeutralizeFormulas() {
        User lecturer = saveUser("GV Võ Minh", "gv.minh@uit.vn", null, "GV9303099", Role.ROLE_LECTURER);
        User st = saveUser("Trần Quốc", "st@uit.vn", "SV9306999", null, Role.ROLE_STUDENT);
        CourseClass cls = saveClass("CS101", "Hệ điều hành", "2026-2027 HK1", lecturer, ClassStatus.ACTIVE);
        saveMember(cls, st, Instant.parse("2026-09-01T00:00:00Z"));

        Instant older = Instant.parse("2026-10-01T08:00:00Z");
        Instant newer = Instant.parse("2026-10-02T08:00:00Z");
        var closed = closedScheduledLesson(cls, newer);
        records.saveAndFlush(AttendanceRecord.builder().session(closed).student(st)
                .status(AttendanceStatus.ABSENT).scannedAt(closed.getClosedAt()).build());
        sessions.saveAndFlush(AttendanceSession.builder()
                .courseClass(cls).status(SessionStatus.OPEN).createdAt(older)
                .occurrenceKey("fixture/" + UUID.randomUUID()).scheduledEndAt(Instant.now().plusSeconds(3600)).build());

        saveAssignment(cls, "\n=1+1", newer.plus(10, ChronoUnit.DAYS), null);
        saveMaterial(cls, "\uFF1D1+1", "javascript:alert(1)", "PDF");
        saveMaterial(cls, "Thông báo", "+SUM(1,2)", "ANNOUNCEMENT");

        var classesCsv = exportService.exportClasses(null, null, null);
        assertThat(classesCsv.rowCount()).isEqualTo(1);

        var sessionsCsv = exportService.exportAttendanceSessions(null, null, null, null);
        List<String[]> sessionRows = parseCsvLines(sessionsCsv.bytes());
        assertThat(sessionRows).hasSize(3);
        assertThat(sessionRows.get(1)[4]).isEqualTo("Đang mở");
        assertThat(sessionRows.get(2)[4]).isEqualTo("Đã đóng");

        var classAlertsCsv = exportService.exportLowAttendanceClasses(null);
        assertThat(classAlertsCsv.rowCount()).isEqualTo(1);

        var assignmentsCsv = exportService.exportAssignments(null, null, null, AdminAssignmentStatus.OVERDUE, null);
        assertThat(assignmentsCsv.rowCount()).isEqualTo(1);
        String assignText = new String(assignmentsCsv.bytes(), 3, assignmentsCsv.bytes().length - 3, StandardCharsets.UTF_8);
        assertThat(assignText).contains("\"'\n=1+1\"");

        var materialsCsv = exportService.exportMaterials(null, null, null, null);
        assertThat(materialsCsv.rowCount()).isEqualTo(2);
        String matText = new String(materialsCsv.bytes(), 3, materialsCsv.bytes().length - 3, StandardCharsets.UTF_8);
        assertThat(matText).contains("'\uFF1D1+1,Tệp học liệu,PDF,");
        assertThat(matText).contains("Thông báo,Thông báo,ANNOUNCEMENT,");
        assertThat(matText).contains("'+SUM(1,2)");
    }

    @Test
    void materialCategoryNormalizationIsConsistentAcrossSummaryTableAndCsv() {
        User lecturer = saveUser("GV Bình", "gv.binh@uit.vn", null, "GV9303055", Role.ROLE_LECTURER);
        CourseClass cls = saveClass("IT009", "Mạng máy tính", "2026-2027 HK1", lecturer, ClassStatus.ACTIVE);

        saveMaterial(cls, "Tệp chuẩn", "/api/v1/storage/files/materials/net.pdf", " pdf ");
        saveMaterial(cls, "Thông báo thường có khoảng trắng", "Nội dung TB thường", " ANNOUNCEMENT ");
        saveMaterial(cls, "Thông báo khẩn chữ thường khoảng trắng", "Nội dung TB khẩn", "  urgent_announcement  ");

        AdminAcademicsSummaryResponse summary = academicsService.getSummary(null, cls.getId());
        assertThat(summary.materialCount()).isEqualTo(3L);
        assertThat(summary.fileMaterialCount()).isEqualTo(1L);
        assertThat(summary.announcementCount()).isEqualTo(2L);
        assertThat(summary.urgentAnnouncementCount()).isEqualTo(1L);

        var files = academicsService.listMaterials(null, null, cls.getId(), AdminMaterialCategory.FILE, 0, 20);
        assertThat(files.items()).hasSize(1);
        assertThat(files.items().get(0).title()).isEqualTo("Tệp chuẩn");

        var announcements = academicsService.listMaterials(null, null, cls.getId(), AdminMaterialCategory.ANNOUNCEMENT, 0, 20);
        assertThat(announcements.items()).hasSize(1);
        assertThat(announcements.items().get(0).title()).isEqualTo("Thông báo thường có khoảng trắng");
        assertThat(announcements.items().get(0).category()).isEqualTo(AdminMaterialCategory.ANNOUNCEMENT);

        var urgents = academicsService.listMaterials(null, null, cls.getId(), AdminMaterialCategory.URGENT_ANNOUNCEMENT, 0, 20);
        assertThat(urgents.items()).hasSize(1);
        assertThat(urgents.items().get(0).title()).isEqualTo("Thông báo khẩn chữ thường khoảng trắng");
        assertThat(urgents.items().get(0).category()).isEqualTo(AdminMaterialCategory.URGENT_ANNOUNCEMENT);

        var csvFiles = exportService.exportMaterials(null, null, cls.getId(), AdminMaterialCategory.FILE);
        assertThat(csvFiles.rowCount()).isEqualTo(1);
        assertThat(new String(csvFiles.bytes(), 3, csvFiles.bytes().length - 3, StandardCharsets.UTF_8))
                .contains("Tệp chuẩn")
                .doesNotContain("Thông báo thường có khoảng trắng")
                .doesNotContain("Thông báo khẩn chữ thường khoảng trắng");

        var csvAnnouncements = exportService.exportMaterials(null, null, cls.getId(), AdminMaterialCategory.ANNOUNCEMENT);
        assertThat(csvAnnouncements.rowCount()).isEqualTo(1);
        assertThat(new String(csvAnnouncements.bytes(), 3, csvAnnouncements.bytes().length - 3, StandardCharsets.UTF_8))
                .contains("Thông báo thường có khoảng trắng");

        var csvUrgents = exportService.exportMaterials(null, null, cls.getId(), AdminMaterialCategory.URGENT_ANNOUNCEMENT);
        assertThat(csvUrgents.rowCount()).isEqualTo(1);
        assertThat(new String(csvUrgents.bytes(), 3, csvUrgents.bytes().length - 3, StandardCharsets.UTF_8))
                .contains("Thông báo khẩn chữ thường khoảng trắng");
    }

    @Test
    void classAndAcademicReportsUseTheSameSemesterIdAfterRename() throws Exception {
        User lecturer = saveUser("GV Học kỳ", "gv.semester@uit.vn", null, "GV9303012", Role.ROLE_LECTURER);
        String originalName = "Học kỳ báo cáo";
        String otherName = "Học kỳ khác";
        String newName = "Học kỳ đã đổi tên";
        CourseClass selected = saveClass("Z-SELECTED", "Lớp cần lọc", originalName, lecturer, ClassStatus.ACTIVE);
        CourseClass other = saveClass("A-OTHER", "Lớp kỳ khác", otherName, lecturer, ClassStatus.ACTIVE);
        Instant now = Instant.now();
        saveAssignment(selected, "Bài tập cần lọc", now.plus(4, ChronoUnit.DAYS), null);
        saveAssignment(other, "Bài tập kỳ khác", now.plus(3, ChronoUnit.DAYS), null);
        saveAssignment(other, "Bài tập thứ hai kỳ khác", now.plus(2, ChronoUnit.DAYS), null);
        saveMaterial(selected, "Học liệu cần lọc", "https://uit.edu.vn/selected.pdf", "PDF");
        saveMaterial(other, "Học liệu kỳ khác", "https://uit.edu.vn/other.pdf", "PDF");
        saveMaterial(other, "Thông báo kỳ khác", "Nội dung thông báo", "ANNOUNCEMENT");

        UUID semesterId = selected.getAcademicSemester().getId();
        assertFilteredAcademicReports(selected.getId(), semesterId, otherName, originalName);

        LocalDate today = LocalDate.now();
        semesterService.update(UUID.randomUUID(), semesterId, new AdminSemesterRequest(
                newName, today, today.plusDays(30), now.minusSeconds(60), now.plusSeconds(60),
                now.plus(31, ChronoUnit.DAYS)));

        assertFilteredAcademicReports(selected.getId(), semesterId, otherName, newName);
        mvc.perform(adminGet("/classes").param("semesterId", semesterId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value(selected.getId().toString()))
                .andExpect(jsonPath("$.data.totalElements").value(1));
        mvc.perform(adminGet("/classes").param("semester", newName))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value(selected.getId().toString()))
                .andExpect(jsonPath("$.data.totalElements").value(1));
        mvc.perform(adminGet("/classes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(2));

        UUID missingId = UUID.randomUUID();
        report("/classes", missingId, newName).andExpect(jsonPath("$.data.totalElements").value(0));
        report("/overview", missingId, newName).andExpect(jsonPath("$.data.classCount").value(0));
        report("/academics/summary", missingId, newName).andExpect(jsonPath("$.data.assignmentCount").value(0));
        for (String path : List.of("/exports/classes", "/exports/assignments", "/exports/materials")) {
            report(path, missingId, newName).andExpect(header().string("X-Export-Row-Count", "0"));
        }
    }

    private void assertFilteredAcademicReports(UUID classId, UUID semesterId, String otherName, String displayName)
            throws Exception {
        report("/classes", semesterId, otherName)
                .andExpect(jsonPath("$.data.items[0].id").value(classId.toString()))
                .andExpect(jsonPath("$.data.items[0].semester").value(displayName))
                .andExpect(jsonPath("$.data.totalElements").value(1));
        report("/overview", semesterId, otherName)
                .andExpect(jsonPath("$.data.classCount").value(1))
                .andExpect(jsonPath("$.data.assignmentCount").value(1))
                .andExpect(jsonPath("$.data.materialCount").value(1));
        report("/academics/summary", semesterId, otherName)
                .andExpect(jsonPath("$.data.assignmentCount").value(1))
                .andExpect(jsonPath("$.data.materialCount").value(1));
        for (String path : List.of("/academics/assignments", "/academics/materials", "/attendance-by-class")) {
            report(path, semesterId, otherName)
                    .andExpect(jsonPath("$.data.items[0].classId").value(classId.toString()))
                    .andExpect(jsonPath("$.data.totalElements").value(1));
        }
        for (String path : List.of("/exports/classes", "/exports/assignments", "/exports/materials")) {
            var result = report(path, semesterId, otherName).andExpect(header().string("X-Export-Row-Count", "1"))
                    .andReturn().getResponse();
            assertThat(result.getContentAsString(StandardCharsets.UTF_8))
                    .contains("Z-SELECTED", displayName)
                    .doesNotContain("A-OTHER", otherName);
        }
    }

    private ResultActions report(String path, UUID semesterId, String legacyName) throws Exception {
        return mvc.perform(adminGet(path)
                        .param("semesterId", semesterId.toString()).param("semester", legacyName).param("size", "1"))
                .andExpect(status().isOk());
    }

    private MockHttpServletRequestBuilder adminGet(String path) {
        return get("/api/v1/admin" + path).with(user("admin").roles("ADMIN"));
    }

    private AttendanceSession closedScheduledLesson(CourseClass course, Instant startsAt) {
        var start = startsAt.atZone(ScheduleService.SCHOOL_ZONE);
        var end = start.plusMinutes(30);
        var date = start.toLocalDate();
        var schedule = schedules.saveAndFlush(ClassSchedule.builder().courseClass(course)
                .dayOfWeek(date.getDayOfWeek().getValue()).startDate(date).endDate(date)
                .startTime(start.toLocalTime()).endTime(end.toLocalTime()).build());
        return sessions.saveAndFlush(AttendanceSession.builder().courseClass(course).status(SessionStatus.CLOSED)
                .occurrenceKey(ScheduleService.regularKey(schedule.getId(), date))
                .createdAt(startsAt).scheduledEndAt(end.toInstant()).closedAt(end.toInstant()).build());
    }

    private User saveUser(String name, String email, String studentId, String lecturerId, Role role) {
        var fixture = User.builder()
                .fullName(name).email(email).studentId(studentId).lecturerId(lecturerId)
                .passwordHash("hash").role(role).status(UserStatus.ACTIVE);
        if (role != Role.ROLE_ADMIN) {
            fixture.academicIssueYear(2093)
                    .academicUnitKey(role == Role.ROLE_STUDENT ? "major-information-systems" : "faculty-information-systems");
        }
        return users.saveAndFlush(fixture.build());
    }

    private CourseClass saveClass(String code, String name, String semester, User lecturer, ClassStatus status) {
        return classes.saveAndFlush(CourseClass.builder()
                .code(code)
                .name(name)
                .semester(semester).academicSemester(SemesterTestFixtures.ensure(semesters, semester))
                .inviteCode(code + "-" + UUID.randomUUID().toString().substring(0, 6))
                .lecturer(lecturer)
                .status(status)
                .build());
    }

    private void saveMember(CourseClass cls, User student, Instant joinedAt) {
        members.saveAndFlush(ClassMember.builder().courseClass(cls).student(student).joinedAt(joinedAt).build());
    }

    private Assignment saveAssignment(CourseClass cls, String title, Instant deadline, String attachmentUrl) {
        return assignments.saveAndFlush(Assignment.builder()
                .courseClass(cls).title(title).deadline(deadline).attachmentUrl(attachmentUrl)
                .createdAt(Instant.now()).build());
    }

    private void saveSubmission(Assignment a, User st, String fileUrl, Instant submittedAt, Double score, String feedback) {
        submissions.saveAndFlush(Submission.builder()
                .assignment(a).student(st).fileUrl(fileUrl).submittedAt(submittedAt)
                .score(score).feedback(feedback).build());
    }

    private void saveMaterial(CourseClass cls, String title, String fileUrl, String fileType) {
        materials.saveAndFlush(Material.builder()
                .courseClass(cls).title(title).fileUrl(fileUrl).fileType(fileType)
                .createdAt(Instant.now()).build());
    }

    private static List<String[]> parseCsvLines(byte[] bytes) {
        String text = new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8);
        List<String[]> rows = new ArrayList<>();
        String[] lines = text.split("\r\n");
        for (String line : lines) {
            if (!line.isEmpty()) {
                rows.add(line.split(",", -1));
            }
        }
        return rows;
    }
}
