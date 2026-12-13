package vn.edu.uit.edulens.service;

import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.dto.response.admin.AdminAcademicsSummaryResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminAssignmentDetailResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminAssignmentItem;
import vn.edu.uit.edulens.dto.response.admin.AdminAssignmentStatus;
import vn.edu.uit.edulens.dto.response.admin.AdminAssignmentSubmissionItem;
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
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class AdminAcademicsService {

    static final String LECTURER_GRADE_PLACEHOLDER = "graded-by-lecturer";
    static final Sort ASSIGNMENT_SORT = Sort.by(Sort.Order.desc("deadline"), Sort.Order.asc("id"));
    static final Sort MATERIAL_SORT = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.asc("id"));

    private final CourseClassRepository classes;
    private final ClassMemberRepository members;
    private final AssignmentRepository assignments;
    private final MaterialRepository materials;
    private final SubmissionRepository submissions;
    private final AdminUrlValidator urlValidator;
    private final Clock clock;

    @Autowired
    public AdminAcademicsService(
            CourseClassRepository classes,
            ClassMemberRepository members,
            AssignmentRepository assignments,
            MaterialRepository materials,
            SubmissionRepository submissions,
            AdminUrlValidator urlValidator
    ) {
        this(classes, members, assignments, materials, submissions, urlValidator,
                Clock.system(ZoneId.of("Asia/Ho_Chi_Minh")));
    }

    AdminAcademicsService(
            CourseClassRepository classes,
            ClassMemberRepository members,
            AssignmentRepository assignments,
            MaterialRepository materials,
            SubmissionRepository submissions,
            AdminUrlValidator urlValidator,
            Clock clock
    ) {
        this.classes = classes;
        this.members = members;
        this.assignments = assignments;
        this.materials = materials;
        this.submissions = submissions;
        this.urlValidator = urlValidator;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public AdminAcademicsSummaryResponse getSummary(String semester, UUID classId) {
        return getSummary(semester, null, classId);
    }

    @Transactional(readOnly = true)
    public AdminAcademicsSummaryResponse getSummary(String semester, UUID semesterId, UUID classId) {
        List<CourseClass> scopedClasses = AdminQuery.findScopedClasses(classes, semester, semesterId).stream()
                .filter(c -> classId == null || classId.equals(c.getId()))
                .toList();

        if (scopedClasses.isEmpty()) {
            return new AdminAcademicsSummaryResponse(
                    0L, 0L, 0L,
                    0L, 0L, 0L, 0L, null,
                    0L, 0L, 0L, 0L, null,
                    0L, 0L, 0L, 0L
            );
        }

        Instant now = clock.instant();
        List<UUID> classIds = scopedClasses.stream().map(CourseClass::getId).toList();
        Map<UUID, Long> memberCounts = members.countByClassIds(classIds).stream()
                .collect(Collectors.toMap(
                        ClassMemberRepository.ClassMemberCount::getClassId,
                        ClassMemberRepository.ClassMemberCount::getMemberCount
                ));

        List<AssignmentRepository.AssignmentSummary> assignmentRows = assignments.findSummariesByCourseClassIdIn(classIds);
        long assignmentCount = assignmentRows.size();
        long openAssignmentCount = assignmentRows.stream()
                .filter(a -> a.getDeadline() != null && a.getDeadline().isAfter(now))
                .count();
        long overdueAssignmentCount = assignmentCount - openAssignmentCount;

        long expectedSubmissionCount = assignmentRows.stream()
                .mapToLong(a -> memberCounts.getOrDefault(a.getClassId(), 0L))
                .sum();
        SubmissionRepository.EnrolledSubmissionStats enrolledStats =
                submissions.summarizeEnrolledActualSubmissionsByClassIds(classIds, LECTURER_GRADE_PLACEHOLDER);
        long enrolledSubmittedCount = enrolledStats != null && enrolledStats.getEnrolledCount() != null
                ? enrolledStats.getEnrolledCount()
                : 0L;
        long onTimeSubmittedCount = enrolledStats != null && enrolledStats.getOnTimeCount() != null
                ? enrolledStats.getOnTimeCount()
                : 0L;
        long lateSubmittedCount = Math.max(0L, enrolledSubmittedCount - onTimeSubmittedCount);
        Double submissionRate = expectedSubmissionCount == 0L
                ? null
                : AdminClassQueryService.roundOneDecimal(enrolledSubmittedCount, expectedSubmissionCount);

        long actualSubmissionCount = submissions.countActualSubmissionsByClassIds(classIds, LECTURER_GRADE_PLACEHOLDER);
        long gradedFileSubmissionCount = submissions.countGradedActualSubmissionsByClassIds(classIds, LECTURER_GRADE_PLACEHOLDER);
        long ungradedSubmissionCount = Math.max(0L, actualSubmissionCount - gradedFileSubmissionCount);
        long directGradedCount = submissions.countDirectGradedByClassIds(classIds, LECTURER_GRADE_PLACEHOLDER);
        Double gradingRate = actualSubmissionCount == 0L
                ? null
                : AdminClassQueryService.roundOneDecimal(gradedFileSubmissionCount, actualSubmissionCount);

        MaterialRepository.MaterialCategoryStats matStats = materials.summarizeCategoriesByClassIds(classIds);
        long materialCount = matStats != null ? matStats.getTotalCount() : 0L;
        long announcementCount = matStats != null ? matStats.getAnnouncementCount() : 0L;
        long urgentAnnouncementCount = matStats != null ? matStats.getUrgentAnnouncementCount() : 0L;
        long fileMaterialCount = Math.max(0L, materialCount - announcementCount);

        return new AdminAcademicsSummaryResponse(
                assignmentCount, openAssignmentCount, overdueAssignmentCount,
                expectedSubmissionCount, enrolledSubmittedCount, onTimeSubmittedCount, lateSubmittedCount, submissionRate,
                actualSubmissionCount, gradedFileSubmissionCount, ungradedSubmissionCount, directGradedCount, gradingRate,
                materialCount, fileMaterialCount, announcementCount, urgentAnnouncementCount
        );
    }

    @Transactional(readOnly = true)
    public AdminSemesterPageResponse<AdminAssignmentItem> listAssignments(
            String q, String semester, UUID classId, AdminAssignmentStatus status, Boolean hasUngraded, int page, int size
    ) {
        return listAssignments(q, semester, null, classId, status, hasUngraded, page, size);
    }

    @Transactional(readOnly = true)
    public AdminSemesterPageResponse<AdminAssignmentItem> listAssignments(
            String q, String semester, UUID semesterId, UUID classId,
            AdminAssignmentStatus status, Boolean hasUngraded, int page, int size
    ) {
        Pageable validated = AdminQuery.page(page, size, "id");
        Pageable paging = PageRequest.of(validated.getPageNumber(), validated.getPageSize(), ASSIGNMENT_SORT);
        Instant now = clock.instant();

        Page<Assignment> assignmentPage = assignments.findAll(
                buildAssignmentSpec(q, semester, semesterId, classId, status, hasUngraded, now),
                paging
        );
        List<AdminAssignmentItem> items = hydrateAssignmentItems(assignmentPage.getContent(), now);
        Page<AdminAssignmentItem> mapped = new org.springframework.data.domain.PageImpl<>(
                items, paging, assignmentPage.getTotalElements()
        );
        return AdminSemesterPageResponse.from(mapped, classes.findAvailableSemesters());
    }

    @Transactional(readOnly = true)
    public AdminAssignmentDetailResponse getAssignmentDetail(UUID assignmentId) {
        Assignment assignment = assignments.findWithClassAndLecturerById(assignmentId)
                .orElseThrow(() -> new AppException(ErrorCode.ASSIGNMENT_NOT_FOUND));

        Instant now = clock.instant();
        AdminAssignmentItem header = hydrateAssignmentItems(List.of(assignment), now).get(0);
        AdminUrlValidator.UrlInspection attachment = urlValidator.inspect(assignment.getAttachmentUrl());

        UUID classId = assignment.getCourseClass().getId();
        List<ClassMember> memberEntities = members.findWithStudentByCourseClassId(classId);
        List<Submission> subEntities = submissions.findWithStudentByAssignmentId(assignmentId);

        Map<UUID, Submission> subByStudent = new LinkedHashMap<>();
        for (Submission sub : subEntities) {
            if (sub.getStudent() != null && sub.getStudent().getId() != null) {
                subByStudent.put(sub.getStudent().getId(), sub);
            }
        }

        List<AdminAssignmentSubmissionItem> rows = new ArrayList<>();
        for (ClassMember member : memberEntities) {
            User student = member.getStudent();
            if (student == null || student.getId() == null) {
                continue;
            }
            Submission sub = subByStudent.remove(student.getId());
            rows.add(toSubmissionItem(assignment, student, true, sub));
        }
        for (Submission droppedSub : subByStudent.values()) {
            User student = droppedSub.getStudent();
            if (student == null || student.getId() == null) {
                continue;
            }
            rows.add(toSubmissionItem(assignment, student, false, droppedSub));
        }

        rows.sort(Comparator.comparing(AdminAssignmentSubmissionItem::enrolled).reversed()
                .thenComparingInt(item -> stateRank(item.submissionState()))
                .thenComparing(AdminAssignmentSubmissionItem::fullName,
                        Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER))
                .thenComparing(AdminAssignmentSubmissionItem::studentId));

        return new AdminAssignmentDetailResponse(
                header.id(),
                header.classId(),
                header.classCode(),
                header.className(),
                header.semester(),
                header.lecturerName(),
                header.title(),
                assignment.getDescription(),
                header.deadline(),
                header.createdAt(),
                header.status(),
                attachment != null,
                attachment != null ? attachment.safeUrl() : null,
                attachment != null && attachment.externalLink(),
                header.expectedCount(),
                header.enrolledSubmittedCount(),
                header.onTimeSubmittedCount(),
                header.lateSubmittedCount(),
                header.submissionRate(),
                header.actualSubmissionCount(),
                header.gradedFileSubmissionCount(),
                header.ungradedSubmissionCount(),
                header.directGradedCount(),
                header.gradingRate(),
                header.averageScore(),
                rows
        );
    }

    @Transactional(readOnly = true)
    public AdminMaterialItem getMaterialDetail(UUID id) {
        return materials.findById(id).map(this::toMaterialItem)
                .orElseThrow(() -> new AppException(ErrorCode.FILE_NOT_FOUND));
    }

    @Transactional(readOnly = true)
    public AdminSemesterPageResponse<AdminMaterialItem> listMaterials(
            String q, String semester, UUID classId, AdminMaterialCategory category, int page, int size
    ) {
        return listMaterials(q, semester, null, classId, category, page, size);
    }

    @Transactional(readOnly = true)
    public AdminSemesterPageResponse<AdminMaterialItem> listMaterials(
            String q, String semester, UUID semesterId, UUID classId, AdminMaterialCategory category, int page, int size
    ) {
        Pageable validated = AdminQuery.page(page, size, "id");
        Pageable paging = PageRequest.of(validated.getPageNumber(), validated.getPageSize(), MATERIAL_SORT);

        Page<AdminMaterialItem> mapped = materials
                .findAll(buildMaterialSpec(q, semester, semesterId, classId, category), paging)
                .map(this::toMaterialItem);
        return AdminSemesterPageResponse.from(mapped, classes.findAvailableSemesters());
    }

    Specification<Assignment> buildAssignmentSpec(
            String q, String semester, UUID semesterId, UUID classId,
            AdminAssignmentStatus status, Boolean hasUngraded, Instant now
    ) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            Join<Assignment, CourseClass> courseJoin = root.join("courseClass", JoinType.INNER);
            Join<CourseClass, User> lecturerJoin = courseJoin.join("lecturer", JoinType.LEFT);

            if (q != null && !q.isBlank()) {
                String pattern = AdminQuery.likePattern(q);
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("title")), pattern, '!'),
                        cb.like(cb.lower(courseJoin.get("code")), pattern, '!'),
                        cb.like(cb.lower(courseJoin.get("name")), pattern, '!'),
                        cb.like(cb.lower(cb.coalesce(lecturerJoin.get("fullName"), "")), pattern, '!')
                ));
            }
            AdminQuery.addSemesterFilter(predicates, courseJoin, cb, semester, semesterId);
            if (classId != null) {
                predicates.add(cb.equal(courseJoin.get("id"), classId));
            }
            if (status == AdminAssignmentStatus.OPEN) {
                predicates.add(cb.greaterThan(root.get("deadline"), now));
            } else if (status == AdminAssignmentStatus.OVERDUE) {
                predicates.add(cb.lessThanOrEqualTo(root.get("deadline"), now));
            }
            if (hasUngraded != null) {
                Subquery<UUID> ungradedSub = query.subquery(UUID.class);
                Root<Submission> subRoot = ungradedSub.from(Submission.class);
                ungradedSub.select(subRoot.get("id")).where(
                        cb.equal(subRoot.get("assignment").get("id"), root.get("id")),
                        cb.notEqual(subRoot.get("fileUrl"), LECTURER_GRADE_PLACEHOLDER),
                        cb.isNull(subRoot.get("score"))
                );
                predicates.add(hasUngraded ? cb.exists(ungradedSub) : cb.not(cb.exists(ungradedSub)));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    Specification<Material> buildMaterialSpec(
            String q, String semester, UUID semesterId, UUID classId, AdminMaterialCategory category
    ) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            Join<Material, CourseClass> courseJoin = root.join("courseClass", JoinType.INNER);
            Join<CourseClass, User> lecturerJoin = courseJoin.join("lecturer", JoinType.LEFT);

            if (q != null && !q.isBlank()) {
                String pattern = AdminQuery.likePattern(q);
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("title")), pattern, '!'),
                        cb.like(cb.lower(courseJoin.get("code")), pattern, '!'),
                        cb.like(cb.lower(courseJoin.get("name")), pattern, '!'),
                        cb.like(cb.lower(cb.coalesce(lecturerJoin.get("fullName"), "")), pattern, '!')
                ));
            }
            AdminQuery.addSemesterFilter(predicates, courseJoin, cb, semester, semesterId);
            if (classId != null) {
                predicates.add(cb.equal(courseJoin.get("id"), classId));
            }
            if (category != null) {
                var upperType = cb.upper(cb.trim(cb.coalesce(root.get("fileType"), "")));
                switch (category) {
                    case URGENT_ANNOUNCEMENT -> predicates.add(cb.equal(upperType, "URGENT_ANNOUNCEMENT"));
                    case ANNOUNCEMENT -> predicates.add(cb.equal(upperType, "ANNOUNCEMENT"));
                    case FILE -> predicates.add(cb.not(upperType.in("ANNOUNCEMENT", "URGENT_ANNOUNCEMENT")));
                }
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    List<AdminAssignmentItem> hydrateAssignmentItems(List<Assignment> assignmentList, Instant now) {
        if (assignmentList.isEmpty()) {
            return List.of();
        }
        List<UUID> classIds = assignmentList.stream()
                .map(a -> a.getCourseClass().getId())
                .distinct()
                .toList();
        List<UUID> assignmentIds = assignmentList.stream()
                .map(Assignment::getId)
                .toList();

        Map<UUID, Long> memberCounts = members.countByClassIds(classIds).stream()
                .collect(Collectors.toMap(
                        ClassMemberRepository.ClassMemberCount::getClassId,
                        ClassMemberRepository.ClassMemberCount::getMemberCount
                ));
        Map<UUID, SubmissionRepository.AssignmentSubmissionAgg> aggByAssignment =
                submissions.summarizeByAssignmentIds(assignmentIds, LECTURER_GRADE_PLACEHOLDER).stream()
                        .collect(Collectors.toMap(
                                SubmissionRepository.AssignmentSubmissionAgg::getAssignmentId,
                                Function.identity()
                        ));

        return assignmentList.stream()
                .map(a -> toAssignmentItem(a, now, memberCounts, aggByAssignment.get(a.getId())))
                .toList();
    }

    AdminMaterialItem toMaterialItem(Material material) {
        CourseClass course = material.getCourseClass();
        String lecturerName = course.getLecturer() != null ? course.getLecturer().getFullName() : "";
        String rawType = material.getFileType();
        String normalizedType = rawType == null ? "" : rawType.trim().toUpperCase(Locale.ROOT);

        AdminMaterialCategory category;
        String displayType;
        String downloadUrl = null;
        boolean externalLink = false;
        String announcementContent = null;

        if ("URGENT_ANNOUNCEMENT".equals(normalizedType)) {
            category = AdminMaterialCategory.URGENT_ANNOUNCEMENT;
            displayType = "URGENT_ANNOUNCEMENT";
            announcementContent = material.getFileUrl();
        } else if ("ANNOUNCEMENT".equals(normalizedType)) {
            category = AdminMaterialCategory.ANNOUNCEMENT;
            displayType = "ANNOUNCEMENT";
            announcementContent = material.getFileUrl();
        } else {
            category = AdminMaterialCategory.FILE;
            displayType = normalizedType.isEmpty() ? "PDF" : rawType.trim();
            AdminUrlValidator.UrlInspection inspected = urlValidator.inspect(material.getFileUrl());
            if (inspected != null) {
                downloadUrl = inspected.safeUrl();
                externalLink = inspected.externalLink();
            }
        }

        return new AdminMaterialItem(
                material.getId(),
                course.getId(),
                course.getCode(),
                course.getName(),
                course.getSemester(),
                lecturerName,
                material.getTitle(),
                category,
                displayType,
                material.getCreatedAt(),
                downloadUrl,
                externalLink,
                announcementContent
        );
    }

    private AdminAssignmentItem toAssignmentItem(
            Assignment assignment,
            Instant now,
            Map<UUID, Long> memberCounts,
            SubmissionRepository.AssignmentSubmissionAgg agg
    ) {
        CourseClass course = assignment.getCourseClass();
        String lecturerName = course.getLecturer() != null ? course.getLecturer().getFullName() : "";
        AdminAssignmentStatus status = assignment.getDeadline() != null && assignment.getDeadline().isAfter(now)
                ? AdminAssignmentStatus.OPEN
                : AdminAssignmentStatus.OVERDUE;
        boolean hasAttachment = urlValidator.inspect(assignment.getAttachmentUrl()) != null;

        long expectedCount = memberCounts.getOrDefault(course.getId(), 0L);
        long enrolledSubmittedCount = agg != null ? agg.getEnrolledCount() : 0L;
        long onTimeSubmittedCount = agg != null ? agg.getOnTimeCount() : 0L;
        long lateSubmittedCount = Math.max(0L, enrolledSubmittedCount - onTimeSubmittedCount);
        Double submissionRate = expectedCount == 0L
                ? null
                : AdminClassQueryService.roundOneDecimal(enrolledSubmittedCount, expectedCount);

        long actualSubmissionCount = agg != null ? agg.getActualCount() : 0L;
        long gradedFileSubmissionCount = agg != null ? agg.getGradedFileCount() : 0L;
        long ungradedSubmissionCount = Math.max(0L, actualSubmissionCount - gradedFileSubmissionCount);
        long directGradedCount = agg != null ? agg.getDirectGradedCount() : 0L;
        Double gradingRate = actualSubmissionCount == 0L
                ? null
                : AdminClassQueryService.roundOneDecimal(gradedFileSubmissionCount, actualSubmissionCount);

        Double averageScore = agg != null && agg.getScoredCount() > 0L
                ? Math.round((agg.getScoreSum() / agg.getScoredCount()) * 10.0) / 10.0
                : null;

        return new AdminAssignmentItem(
                assignment.getId(),
                course.getId(),
                course.getCode(),
                course.getName(),
                course.getSemester(),
                lecturerName,
                assignment.getTitle(),
                assignment.getDeadline(),
                assignment.getCreatedAt(),
                status,
                hasAttachment,
                expectedCount,
                enrolledSubmittedCount,
                onTimeSubmittedCount,
                lateSubmittedCount,
                submissionRate,
                actualSubmissionCount,
                gradedFileSubmissionCount,
                ungradedSubmissionCount,
                directGradedCount,
                gradingRate,
                averageScore
        );
    }

    private AdminAssignmentSubmissionItem toSubmissionItem(
            Assignment assignment, User student, boolean enrolled, Submission sub
    ) {
        if (sub == null) {
            return new AdminAssignmentSubmissionItem(
                    null,
                    student.getId(),
                    student.getFullName(),
                    student.getEmail(),
                    AdminClassQueryService.normalizeCode(student.getStudentId()),
                    enrolled,
                    AdminSubmissionState.NOT_SUBMITTED,
                    null,
                    null,
                    false,
                    null,
                    null
            );
        }

        boolean directGraded = LECTURER_GRADE_PLACEHOLDER.equals(sub.getFileUrl());
        AdminSubmissionState state;
        String safeFileUrl = null;
        boolean fileExternalLink = false;
        if (directGraded) {
            state = AdminSubmissionState.DIRECT_GRADED;
        } else {
            boolean late = sub.getSubmittedAt() != null
                    && assignment.getDeadline() != null
                    && sub.getSubmittedAt().isAfter(assignment.getDeadline());
            state = late ? AdminSubmissionState.LATE : AdminSubmissionState.ON_TIME;
            AdminUrlValidator.UrlInspection inspected = urlValidator.inspect(sub.getFileUrl());
            if (inspected != null) {
                safeFileUrl = inspected.safeUrl();
                fileExternalLink = inspected.externalLink();
            }
        }

        return new AdminAssignmentSubmissionItem(
                sub.getId(),
                student.getId(),
                student.getFullName(),
                student.getEmail(),
                AdminClassQueryService.normalizeCode(student.getStudentId()),
                enrolled,
                state,
                sub.getSubmittedAt(),
                safeFileUrl,
                fileExternalLink,
                sub.getScore(),
                sub.getFeedback()
        );
    }

    private static int stateRank(AdminSubmissionState state) {
        return switch (state) {
            case LATE -> 0;
            case ON_TIME -> 1;
            case DIRECT_GRADED -> 2;
            case NOT_SUBMITTED -> 3;
        };
    }
}
