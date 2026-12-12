package vn.edu.uit.edulens.service;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.domain.Specification;
import vn.edu.uit.edulens.dto.response.admin.AdminAcademicsSummaryResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminAssignmentDetailResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminAssignmentItem;
import vn.edu.uit.edulens.dto.response.admin.AdminAssignmentStatus;
import vn.edu.uit.edulens.dto.response.admin.AdminMaterialCategory;
import vn.edu.uit.edulens.dto.response.admin.AdminMaterialItem;
import vn.edu.uit.edulens.dto.response.admin.AdminSemesterPageResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminSubmissionState;
import vn.edu.uit.edulens.entity.Assignment;
import vn.edu.uit.edulens.entity.ClassMember;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.Material;
import vn.edu.uit.edulens.entity.Submission;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.AssignmentRepository;
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.MaterialRepository;
import vn.edu.uit.edulens.repository.SubmissionRepository;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AdminAcademicsServiceTest {

    private final CourseClassRepository classes = mock(CourseClassRepository.class);
    private final ClassMemberRepository members = mock(ClassMemberRepository.class);
    private final AssignmentRepository assignments = mock(AssignmentRepository.class);
    private final MaterialRepository materials = mock(MaterialRepository.class);
    private final SubmissionRepository submissions = mock(SubmissionRepository.class);
    private final AdminUrlValidator urlValidator = new AdminUrlValidator("https://api.uniclass.example");
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-30T10:00:00Z"), ZoneId.of("Asia/Ho_Chi_Minh"));

    private final AdminAcademicsService service = new AdminAcademicsService(
            classes, members, assignments, materials, submissions, urlValidator, clock
    );

    @Test
    void getSummarySeparatesAssignmentDeadlinesAndMaterialCategoriesAndScopesByClassId() {
        UUID classId1 = UUID.randomUUID();
        UUID classId2 = UUID.randomUUID();
        CourseClass cls1 = courseClass(classId1, "IT001", "2026-2027 HK1");
        CourseClass cls2 = courseClass(classId2, "IT002", "2026-2027 HK1");

        when(classes.findWithLecturerBySemester("2026-2027 HK1")).thenReturn(List.of(cls1, cls2));
        when(members.countByClassIds(List.of(classId1))).thenReturn(List.of(memberCount(classId1, 2L)));

        UUID aOpen = UUID.randomUUID();
        UUID aOverdue = UUID.randomUUID();
        when(assignments.findSummariesByCourseClassIdIn(List.of(classId1))).thenReturn(List.of(
                assignmentSummary(aOpen, classId1, Instant.parse("2026-12-01T10:00:00Z")),
                assignmentSummary(aOverdue, classId1, Instant.parse("2026-11-30T10:00:00Z"))
        ));
        when(submissions.countActualSubmissionsByClassIds(List.of(classId1), "graded-by-lecturer")).thenReturn(3L);
        when(submissions.countGradedActualSubmissionsByClassIds(List.of(classId1), "graded-by-lecturer")).thenReturn(2L);
        when(submissions.countDirectGradedByClassIds(List.of(classId1), "graded-by-lecturer")).thenReturn(1L);
        when(submissions.summarizeEnrolledActualSubmissionsByClassIds(List.of(classId1), "graded-by-lecturer"))
                .thenReturn(enrolledStats(2L, 1L));
        when(materials.summarizeCategoriesByClassIds(List.of(classId1)))
                .thenReturn(materialStats(5L, 2L, 1L));

        AdminAcademicsSummaryResponse summary = service.getSummary("2026-2027 HK1", classId1);

        assertThat(summary.assignmentCount()).isEqualTo(2L);
        assertThat(summary.openAssignmentCount()).isEqualTo(1L);
        assertThat(summary.overdueAssignmentCount()).isEqualTo(1L);
        assertThat(summary.expectedSubmissionCount()).isEqualTo(4L);
        assertThat(summary.enrolledSubmittedCount()).isEqualTo(2L);
        assertThat(summary.onTimeSubmittedCount()).isEqualTo(1L);
        assertThat(summary.lateSubmittedCount()).isEqualTo(1L);
        assertThat(summary.submissionRate()).isEqualTo(50.0);
        assertThat(summary.actualSubmissionCount()).isEqualTo(3L);
        assertThat(summary.gradedFileSubmissionCount()).isEqualTo(2L);
        assertThat(summary.ungradedSubmissionCount()).isEqualTo(1L);
        assertThat(summary.directGradedCount()).isEqualTo(1L);
        assertThat(summary.gradingRate()).isEqualTo(66.7);
        assertThat(summary.materialCount()).isEqualTo(5L);
        assertThat(summary.fileMaterialCount()).isEqualTo(3L);
        assertThat(summary.announcementCount()).isEqualTo(2L);
        assertThat(summary.urgentAnnouncementCount()).isEqualTo(1L);
    }

    @Test
    void getSummaryReturnsNullRatesWhenNoMatchingClassOrSubmissions() {
        when(classes.findAllWithLecturer()).thenReturn(List.of());

        AdminAcademicsSummaryResponse summary = service.getSummary(null, UUID.randomUUID());

        assertThat(summary.assignmentCount()).isZero();
        assertThat(summary.submissionRate()).isNull();
        assertThat(summary.gradingRate()).isNull();
        assertThat(summary.materialCount()).isZero();
    }

    @Test
    void listAssignmentsAndDetailIncludeDroppedStudentsSanitizeUrlsAndHideDirectGradedFileUrl() {
        UUID classId = UUID.randomUUID();
        UUID assignmentId = UUID.randomUUID();
        CourseClass cls = courseClass(classId, "SE104", "2026-2027 HK1");
        Assignment assignment = Assignment.builder()
                .id(assignmentId)
                .courseClass(cls)
                .title("Lab 01")
                .description("Mô tả")
                .deadline(Instant.parse("2026-12-01T10:00:00Z"))
                .attachmentUrl("https://drive.google.com/file/d/xyz")
                .createdAt(Instant.parse("2026-11-20T08:00:00Z"))
                .build();

        when(classes.findAvailableSemesters()).thenReturn(List.of("2026-2027 HK1"));
        when(assignments.findAll(any(Specification.class), any(org.springframework.data.domain.Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(assignment), PageRequest.of(0, 20), 1));
        when(members.countByClassIds(List.of(classId))).thenReturn(List.of(memberCount(classId, 3L)));
        when(submissions.summarizeByAssignmentIds(List.of(assignmentId), "graded-by-lecturer"))
                .thenReturn(List.of(assignmentAgg(assignmentId, 2L, 1L, 1L, 2L, 1L, 2L, 16.5)));

        AdminSemesterPageResponse<AdminAssignmentItem> page = service.listAssignments(null, null, null, null, null, 0, 20);
        assertThat(page.items()).hasSize(1);
        AdminAssignmentItem item = page.items().get(0);
        assertThat(item.status()).isEqualTo(AdminAssignmentStatus.OPEN);
        assertThat(item.hasAttachment()).isTrue();
        assertThat(item.submissionRate()).isEqualTo(66.7);
        assertThat(item.ungradedSubmissionCount()).isEqualTo(1L);
        assertThat(item.directGradedCount()).isEqualTo(1L);
        assertThat(item.gradingRate()).isEqualTo(50.0);
        assertThat(item.averageScore()).isEqualTo(8.3);

        User sv1 = User.builder().id(UUID.randomUUID()).fullName("An").email("an@uit.vn").studentId("00123456").role(Role.ROLE_STUDENT).build();
        User sv2 = User.builder().id(UUID.randomUUID()).fullName("Bình").email("binh@uit.vn").studentId(" ").role(Role.ROLE_STUDENT).build();
        User sv3 = User.builder().id(UUID.randomUUID()).fullName("Cường").email("cuong@uit.vn").studentId("22520003").role(Role.ROLE_STUDENT).build();
        User svDropped = User.builder().id(UUID.randomUUID()).fullName("Dũng").email("dung@uit.vn").studentId("22520004").role(Role.ROLE_STUDENT).build();

        ClassMember m1 = ClassMember.builder().courseClass(cls).student(sv1).joinedAt(Instant.parse("2026-09-01T00:00:00Z")).build();
        ClassMember m2 = ClassMember.builder().courseClass(cls).student(sv2).joinedAt(Instant.parse("2026-09-01T00:00:00Z")).build();
        ClassMember m3 = ClassMember.builder().courseClass(cls).student(sv3).joinedAt(Instant.parse("2026-09-01T00:00:00Z")).build();

        Submission subOnTimeUnsafeUrl = Submission.builder()
                .id(UUID.randomUUID()).assignment(assignment).student(sv1)
                .fileUrl("javascript:alert(1)")
                .submittedAt(Instant.parse("2026-11-30T09:00:00Z"))
                .score(8.5).feedback("Tốt")
                .build();
        Submission subDirectGraded = Submission.builder()
                .id(UUID.randomUUID()).assignment(assignment).student(sv2)
                .fileUrl("graded-by-lecturer")
                .submittedAt(Instant.parse("2026-11-30T09:30:00Z"))
                .score(8.0)
                .build();
        Submission subDroppedLate = Submission.builder()
                .id(UUID.randomUUID()).assignment(assignment).student(svDropped)
                .fileUrl("/api/v1/storage/files/submissions/bai.pdf")
                .submittedAt(Instant.parse("2026-12-02T10:00:00Z"))
                .build();

        when(assignments.findWithClassAndLecturerById(assignmentId)).thenReturn(Optional.of(assignment));
        when(members.findWithStudentByCourseClassId(classId)).thenReturn(List.of(m1, m2, m3));
        when(submissions.findWithStudentByAssignmentId(assignmentId))
                .thenReturn(List.of(subOnTimeUnsafeUrl, subDirectGraded, subDroppedLate));

        AdminAssignmentDetailResponse detail = service.getAssignmentDetail(assignmentId);
        assertThat(detail.attachmentUrl()).isEqualTo("https://drive.google.com/file/d/xyz");
        assertThat(detail.attachmentExternalLink()).isTrue();
        assertThat(detail.submissions()).hasSize(4);

        var rowDirect = detail.submissions().stream().filter(s -> s.studentId().equals(sv2.getId())).findFirst().orElseThrow();
        assertThat(rowDirect.submissionState()).isEqualTo(AdminSubmissionState.DIRECT_GRADED);
        assertThat(rowDirect.fileUrl()).isNull();
        assertThat(rowDirect.studentCode()).isNull();

        var rowUnsafe = detail.submissions().stream().filter(s -> s.studentId().equals(sv1.getId())).findFirst().orElseThrow();
        assertThat(rowUnsafe.submissionState()).isEqualTo(AdminSubmissionState.ON_TIME);
        assertThat(rowUnsafe.fileUrl()).isNull();
        assertThat(rowUnsafe.studentCode()).isEqualTo("00123456");

        var rowNotSubmitted = detail.submissions().stream().filter(s -> s.studentId().equals(sv3.getId())).findFirst().orElseThrow();
        assertThat(rowNotSubmitted.submissionState()).isEqualTo(AdminSubmissionState.NOT_SUBMITTED);

        var rowDropped = detail.submissions().stream().filter(s -> s.studentId().equals(svDropped.getId())).findFirst().orElseThrow();
        assertThat(rowDropped.enrolled()).isFalse();
        assertThat(rowDropped.submissionState()).isEqualTo(AdminSubmissionState.LATE);
        assertThat(rowDropped.fileUrl()).isEqualTo("/api/v1/storage/files/submissions/bai.pdf");
        assertThat(rowDropped.fileExternalLink()).isFalse();
    }

    @Test
    void materialDetailUsesTheSameProjectionAsTheList() {
        CourseClass course = courseClass(UUID.randomUUID(), "NT118", "HK1");
        for (String type : List.of(" urgent_announcement ", "PDF")) {
            Material item = Material.builder().id(UUID.randomUUID()).courseClass(course).title("Cùng tên")
                    .fileUrl("/api/v1/storage/files/materials/ch1.pdf").fileType(type).build();
            when(materials.findById(item.getId())).thenReturn(Optional.of(item));
            assertThat(service.getMaterialDetail(item.getId())).isEqualTo(service.toMaterialItem(item));
        }
        assertThrows(AppException.class, () -> service.getMaterialDetail(UUID.randomUUID()));
    }

    @Test
    void listMaterialsSeparatesFilesFromAnnouncementsAndSanitizesUrls() {
        CourseClass cls = courseClass(UUID.randomUUID(), "NT118", "2026-2027 HK1");
        Material fileMat = Material.builder()
                .id(UUID.randomUUID()).courseClass(cls).title("Slide chương 1")
                .fileUrl("https://files.example.test/storage/v1/object/public/uniclass-files/materials/ch1.pdf")
                .fileType(null)
                .createdAt(Instant.parse("2026-11-29T08:00:00Z"))
                .build();
        Material unsafeFile = Material.builder()
                .id(UUID.randomUUID()).courseClass(cls).title("File lỗi")
                .fileUrl("/api/v1/storage/files/materials/%2e%2e/x.pdf")
                .fileType("DOCX")
                .createdAt(Instant.parse("2026-11-28T08:00:00Z"))
                .build();
        Material announcement = Material.builder()
                .id(UUID.randomUUID()).courseClass(cls).title("Nghỉ học")
                .fileUrl("Lớp chuyển sang thứ 5 tuần sau")
                .fileType("urgent_announcement")
                .createdAt(Instant.parse("2026-11-27T08:00:00Z"))
                .build();

        when(classes.findAvailableSemesters()).thenReturn(List.of("2026-2027 HK1"));
        when(materials.findAll(any(Specification.class), any(org.springframework.data.domain.Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(fileMat, unsafeFile, announcement), PageRequest.of(0, 20), 3));

        AdminSemesterPageResponse<AdminMaterialItem> page = service.listMaterials(null, null, null, null, 0, 20);
        assertThat(page.items()).hasSize(3);

        AdminMaterialItem first = page.items().get(0);
        assertThat(first.category()).isEqualTo(AdminMaterialCategory.FILE);
        assertThat(first.fileType()).isEqualTo("PDF");
        assertThat(first.downloadUrl()).startsWith("https://files.example.test/");
        assertThat(first.externalLink()).isTrue();
        assertThat(first.announcementContent()).isNull();

        AdminMaterialItem second = page.items().get(1);
        assertThat(second.category()).isEqualTo(AdminMaterialCategory.FILE);
        assertThat(second.downloadUrl()).isNull();

        AdminMaterialItem third = page.items().get(2);
        assertThat(third.category()).isEqualTo(AdminMaterialCategory.URGENT_ANNOUNCEMENT);
        assertThat(third.downloadUrl()).isNull();
        assertThat(third.announcementContent()).isEqualTo("Lớp chuyển sang thứ 5 tuần sau");
    }

    @Test
    void getAssignmentDetailThrowsNotFoundWhenMissing() {
        UUID missing = UUID.randomUUID();
        when(assignments.findWithClassAndLecturerById(missing)).thenReturn(Optional.empty());

        AppException ex = assertThrows(AppException.class, () -> service.getAssignmentDetail(missing));
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.ASSIGNMENT_NOT_FOUND);
    }

    private static CourseClass courseClass(UUID id, String code, String semester) {
        User lecturer = User.builder().id(UUID.randomUUID()).fullName("GV A").role(Role.ROLE_LECTURER).build();
        return CourseClass.builder()
                .id(id).code(code).name("Môn " + code).semester(semester).lecturer(lecturer).status(ClassStatus.ACTIVE)
                .build();
    }

    private static ClassMemberRepository.ClassMemberCount memberCount(UUID classId, long count) {
        return new ClassMemberRepository.ClassMemberCount() {
            @Override public UUID getClassId() { return classId; }
            @Override public long getMemberCount() { return count; }
        };
    }

    private static AssignmentRepository.AssignmentSummary assignmentSummary(UUID id, UUID classId, Instant deadline) {
        return new AssignmentRepository.AssignmentSummary() {
            @Override public UUID getId() { return id; }
            @Override public UUID getClassId() { return classId; }
            @Override public Instant getDeadline() { return deadline; }
            @Override public Instant getCreatedAt() { return deadline.minusSeconds(3600); }
        };
    }

    private static SubmissionRepository.EnrolledSubmissionStats enrolledStats(long enrolledCount, long onTimeCount) {
        return new SubmissionRepository.EnrolledSubmissionStats() {
            @Override public Long getEnrolledCount() { return enrolledCount; }
            @Override public Long getOnTimeCount() { return onTimeCount; }
        };
    }

    private static MaterialRepository.MaterialCategoryStats materialStats(long total, long announcementCount, long urgentCount) {
        return new MaterialRepository.MaterialCategoryStats() {
            @Override public long getTotalCount() { return total; }
            @Override public long getAnnouncementCount() { return announcementCount; }
            @Override public long getUrgentAnnouncementCount() { return urgentCount; }
        };
    }

    private static SubmissionRepository.AssignmentSubmissionAgg assignmentAgg(
            UUID assignmentId, long actual, long gradedFile, long directGraded,
            long enrolled, long onTime, long scoredCount, double scoreSum
    ) {
        return new SubmissionRepository.AssignmentSubmissionAgg() {
            @Override public UUID getAssignmentId() { return assignmentId; }
            @Override public long getActualCount() { return actual; }
            @Override public long getGradedFileCount() { return gradedFile; }
            @Override public long getDirectGradedCount() { return directGraded; }
            @Override public long getEnrolledCount() { return enrolled; }
            @Override public long getOnTimeCount() { return onTime; }
            @Override public long getScoredCount() { return scoredCount; }
            @Override public double getScoreSum() { return scoreSum; }
        };
    }
}
