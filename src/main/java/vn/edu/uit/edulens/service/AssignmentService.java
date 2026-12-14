package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import vn.edu.uit.edulens.dto.request.CreateAssignmentRequest;
import vn.edu.uit.edulens.dto.request.GradeSubmissionRequest;
import vn.edu.uit.edulens.dto.request.SubmitAssignmentRequest;
import vn.edu.uit.edulens.dto.response.AssignmentDetailResponse;
import vn.edu.uit.edulens.dto.response.AssignmentSubmissionListResponse;
import vn.edu.uit.edulens.dto.response.ClassDetailResponse;
import vn.edu.uit.edulens.entity.Assignment;
import vn.edu.uit.edulens.entity.ClassMember;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.Submission;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.AssignmentRepository;
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.SubmissionRepository;
import vn.edu.uit.edulens.repository.UserRepository;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class AssignmentService {

    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter LEGACY_ANDROID_DEADLINE =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss").withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter NOTIFICATION_DEADLINE =
            DateTimeFormatter.ofPattern("dd/MM/uuuu · HH:mm").withZone(VN_ZONE);

    private final AssignmentRepository assignmentRepository;
    private final SubmissionRepository submissionRepository;
    private final UserRepository userRepository;
    private final CourseClassRepository courseClassRepository;
    private final ClassMemberRepository classMemberRepository;
    private final ClassAccessService classAccess;
    private final FileAccessService fileAccess;

    @org.springframework.beans.factory.annotation.Autowired
    private NotificationService notificationService;

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate gradeJdbc;

    private record DraftGrade(UUID studentId, double score, String feedback, UUID submissionId,
                              Instant submittedAt, boolean snapshotCaptured, UUID revision, boolean currentStudent) {
        String versionKey() {
            return studentId + ":" + revision;
        }
    }

    public void setNotificationService(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @Transactional(readOnly = true)
    public AssignmentDetailResponse getAssignmentDetail(UUID assignmentId, UUID userId, Role role) {
        Assignment assignment = assignmentRepository.findById(assignmentId)
                .orElseThrow(() -> new AppException(ErrorCode.ASSIGNMENT_NOT_FOUND));

        classAccess.requireClassRead(assignment.getCourseClass(), userId, role);
        Optional<Submission> subOpt = role == Role.ROLE_STUDENT
                ? submissionRepository.findByAssignmentIdAndStudentId(assignmentId, userId)
                : Optional.empty();

        return buildAssignmentDetailResponse(assignment, subOpt);
    }

    @Transactional
    public ClassDetailResponse.ClassAssignmentItem createAssignment(UUID classId, UUID lecturerId, CreateAssignmentRequest request) {
        if (request == null || request.getTitle() == null || request.getTitle().isBlank()) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Tiêu đề bài tập không được để trống");
        }

        CourseClass cc = courseClassRepository.findForUpdateById(classId)
                .orElseThrow(() -> new AppException(ErrorCode.CLASS_NOT_FOUND));

        classAccess.requireLecturer(cc, lecturerId);
        if (cc.getStatus() == ClassStatus.ARCHIVED) {
            throw new AppException(ErrorCode.CLASS_ARCHIVED);
        }

        Instant deadlineInstant = parseDeadline(request.getDeadline());

        String attachmentUrl = request.getAttachmentUrl();
        if (attachmentUrl != null && !attachmentUrl.isBlank()) {
            attachmentUrl = fileAccess.attachManagedFile(attachmentUrl, lecturerId, Set.of("assignments"));
        } else {
            attachmentUrl = null;
        }

        Assignment assignment = Assignment.builder()
                .id(UUID.randomUUID())
                .courseClass(cc)
                .title(request.getTitle().trim())
                .description(request.getDescription() != null ? request.getDescription().trim() : null)
                .deadline(deadlineInstant)
                .attachmentUrl(attachmentUrl)
                .createdAt(Instant.now())
                .build();

        Assignment saved = assignmentRepository.save(assignment);
        Assignment effective = saved != null ? saved : assignment;

        if (Boolean.TRUE.equals(request.getNotifyStudents()) && notificationService != null) {
            try {
                String deadlineDisplay = NOTIFICATION_DEADLINE.format(effective.getDeadline());
                notificationService.notifyClassStudents(
                        classId,
                        "Bài tập mới: " + effective.getTitle(),
                        "Hạn nộp: " + deadlineDisplay,
                        Map.of(
                                "type", "NEW_ASSIGNMENT",
                                "classId", classId.toString(),
                                "assignmentId", effective.getId().toString()
                        )
                );
            } catch (Exception e) {
                log.warn("Failed to notify students of new assignment: {}", e.getMessage());
            }
        }

        return new ClassDetailResponse.ClassAssignmentItem(
                effective.getId(),
                effective.getTitle(),
                effective.getDescription(),
                effective.getDeadline() != null ? effective.getDeadline().toString() : "",
                effective.getAttachmentUrl(),
                false,
                null,
                null
        );
    }

    @Transactional
    public void deleteAssignment(UUID classId, UUID assignmentId, UUID lecturerId) {
        CourseClass cc = courseClassRepository.findForUpdateById(classId)
                .orElseThrow(() -> new AppException(ErrorCode.CLASS_NOT_FOUND));

        classAccess.requireLecturer(cc, lecturerId);
        if (cc.getStatus() == ClassStatus.ARCHIVED) {
            throw new AppException(ErrorCode.CLASS_ARCHIVED);
        }

        Assignment assignment = assignmentRepository.findById(assignmentId)
                .orElseThrow(() -> new AppException(ErrorCode.ASSIGNMENT_NOT_FOUND));

        if (assignment.getCourseClass() == null || !assignment.getCourseClass().getId().equals(classId)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }

        List<Submission> subs = submissionRepository.findByAssignmentId(assignmentId);
        if (subs != null && !subs.isEmpty()) {
            submissionRepository.deleteAll(subs);
        }

        assignmentRepository.delete(assignment);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AssignmentSubmissionListResponse getAssignmentSubmissions(UUID assignmentId, UUID lecturerId) {
        Assignment assignment = assignmentRepository.findById(assignmentId)
                .orElseThrow(() -> new AppException(ErrorCode.ASSIGNMENT_NOT_FOUND));

        CourseClass cc = assignment.getCourseClass();
        classAccess.requireLecturer(cc, lecturerId);
        String classCode = cc != null ? cc.getCode() : "";
        String deadlineStr = assignment.getDeadline() != null ? assignment.getDeadline().toString() : "";

        List<ClassMember> members = (cc != null && cc.getId() != null)
                ? classMemberRepository.findByCourseClassId(cc.getId())
                : Collections.emptyList();
        List<Submission> existingSubmissions = submissionRepository.findByAssignmentId(assignmentId);

        Map<UUID, Submission> submissionByStudent = new LinkedHashMap<>();
        if (existingSubmissions != null) {
            for (Submission sub : existingSubmissions) {
                if (sub != null && sub.getStudent() != null && sub.getStudent().getId() != null) {
                    submissionByStudent.put(sub.getStudent().getId(), sub);
                }
            }
        }

        Map<String, String> filenames = fileAccess == null ? Map.of() : fileAccess.displayNamesForLinkedFiles(
                submissionByStudent.values().stream().map(Submission::getFileUrl).toList());
        if (filenames == null) filenames = Map.of();
        List<AssignmentSubmissionListResponse.SubmissionItem> items = new ArrayList<>();
        int submittedCount = 0;
        int gradedCount = 0;
        int onTimeCount = 0;
        int lateCount = 0;
        int notSubmittedCount = 0;

        if (members != null) {
            for (ClassMember member : members) {
                User student = member.getStudent();
                if (student == null || student.getId() == null) continue;

                Submission sub = submissionByStudent.remove(student.getId());
                AssignmentSubmissionListResponse.SubmissionItem item = buildSubmissionItem(assignment, student, sub, filenames);
                items.add(item);

                if (item.isSubmitted()) {
                    submittedCount++;
                    if (item.isLate()) {
                        lateCount++;
                    } else {
                        onTimeCount++;
                    }
                    if (item.getScore() != null) {
                        gradedCount++;
                    }
                } else {
                    notSubmittedCount++;
                }
            }
        }

        for (Submission remainingSub : submissionByStudent.values()) {
            User student = remainingSub.getStudent();
            AssignmentSubmissionListResponse.SubmissionItem item = buildSubmissionItem(assignment, student, remainingSub, filenames);
            items.add(item);
            if (item.isSubmitted()) {
                submittedCount++;
                if (item.isLate()) {
                    lateCount++;
                } else {
                    onTimeCount++;
                }
                if (item.getScore() != null) {
                    gradedCount++;
                }
            } else {
                notSubmittedCount++;
            }
        }

        if (gradeJdbc != null) {
            var drafts = loadDrafts(assignmentId, cc.getId(), null);
            Map<UUID, DraftGrade> draftsByStudent = new LinkedHashMap<>();
            for (DraftGrade draft : drafts) draftsByStudent.put(draft.studentId(), draft);
            String currentDraftsVersion = currentDraftsVersion(drafts);
            for (var item : items) {
                DraftGrade draft = draftsByStudent.get(item.getStudentId());
                if (draft != null) {
                    item.setDraftScore(draft.score());
                    item.setDraftFeedback(draft.feedback());
                }
                item.setDraftVersion(draftVersion(draft));
                item.setDraftBatchVersion(draftBatchVersion(assignmentId, item.getStudentId(), currentDraftsVersion, draft));
            }
        }
        return AssignmentSubmissionListResponse.builder()
                .assignmentId(assignment.getId())
                .assignmentTitle(assignment.getTitle())
                .classCode(classCode)
                .deadline(deadlineStr)
                .totalStudents(items.size())
                .submittedCount(submittedCount)
                .gradedCount(gradedCount)
                .onTimeCount(onTimeCount)
                .lateCount(lateCount)
                .notSubmittedCount(notSubmittedCount)
                .submissions(items)
                .build();
    }

    @Transactional
    public AssignmentSubmissionListResponse gradeSubmission(
            UUID assignmentId,
            UUID studentId,
            UUID lecturerId,
            GradeSubmissionRequest request
    ) {
        if (request == null || request.getScore() == null || !Double.isFinite(request.getScore())
                || request.getScore() < 0.0 || request.getScore() > 10.0) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Điểm số phải nằm trong khoảng từ 0.0 đến 10.0");
        }

        UUID classId = assignmentRepository.findClassIdByAssignmentId(assignmentId)
                .orElseThrow(() -> new AppException(ErrorCode.ASSIGNMENT_NOT_FOUND));
        CourseClass course = courseClassRepository.findForUpdateById(classId)
                .orElseThrow(() -> new AppException(ErrorCode.ASSIGNMENT_NOT_FOUND));
        classAccess.requireLecturer(course, lecturerId);
        Assignment assignment = assignmentRepository.findById(assignmentId)
                .orElseThrow(() -> new AppException(ErrorCode.ASSIGNMENT_NOT_FOUND));
        if (course.getStatus() == ClassStatus.ARCHIVED) throw new AppException(ErrorCode.CLASS_ARCHIVED);
        String action = request.getAction();
        if (action != null && !Set.of("SAVE_DRAFT", "PUBLISH_ONE", "PUBLISH_ALL").contains(action)) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Thao tác chấm điểm không hợp lệ");
        }
        boolean publishAll = "PUBLISH_ALL".equals(action);
        boolean saveDraft = "SAVE_DRAFT".equals(action);
        var existing = submissionRepository.findByAssignmentIdAndStudentId(assignmentId, studentId);
        if ((!publishAll && existing.isEmpty()) || saveDraft) {
            classAccess.requireCurrentStudent(course.getId(), studentId);
        }

        double score = Math.round(request.getScore() * 10.0) / 10.0;
        String feedback = request.getFeedback() == null ? null : request.getFeedback().trim();
        if (action == null) {
            // Legacy requests publish one student's grade without consuming drafts.
            publishGrade(assignment, studentId, score, feedback);
            return getAssignmentSubmissions(assignmentId, lecturerId);
        }

        if (!StringUtils.hasText(request.getSubmissionVersion())
                || (!publishAll && !StringUtils.hasText(request.getDraftVersion()))
                || (publishAll && !StringUtils.hasText(request.getDraftBatchVersion()))) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Vui lòng tải lại danh sách để xác nhận phiên bản chấm điểm.");
        }
        if (!request.getSubmissionVersion().equals(submissionVersion(assignmentId, studentId, existing.orElse(null)))) {
            throw new AppException(ErrorCode.GRADING_VERSION_CONFLICT);
        }

        var drafts = loadDrafts(assignmentId, classId, publishAll ? null : studentId);
        var selectedDraft = drafts.stream().filter(draft -> draft.studentId().equals(studentId))
                .findFirst().orElse(null);
        if (!publishAll && !request.getDraftVersion().equals(draftVersion(selectedDraft))) {
            throw new AppException(ErrorCode.GRADING_VERSION_CONFLICT);
        }

        if (saveDraft) {
            gradeJdbc.update("""
                    insert into grade_drafts(assignment_id, student_id, score, feedback, submission_id, submitted_at, snapshot_captured, revision)
                    values (?, ?, ?, ?, ?, ?, true, ?)
                    on conflict (assignment_id, student_id) do update set score=excluded.score,
                    feedback=excluded.feedback, updated_at=now(), submission_id=excluded.submission_id,
                    submitted_at=excluded.submitted_at, snapshot_captured=true, revision=excluded.revision
                    """, assignmentId, studentId, score, feedback, existing.map(Submission::getId).orElse(null),
                    existing.map(Submission::getSubmittedAt).map(java.sql.Timestamp::from).orElse(null), UUID.randomUUID());
            return getAssignmentSubmissions(assignmentId, lecturerId);
        }

        var applicableDrafts = drafts.stream()
                .filter(draft -> draft.studentId().equals(studentId) || draft.currentStudent())
                .toList();
        if (publishAll) {
            if (existing.isEmpty() && selectedDraft == null) {
                classAccess.requireCurrentStudent(classId, studentId);
            }
            String expectedBatchVersion = draftBatchVersion(assignmentId, studentId, currentDraftsVersion(drafts), selectedDraft);
            if (applicableDrafts.isEmpty() || !request.getDraftBatchVersion().equals(expectedBatchVersion)
                    || (existing.isEmpty() && selectedDraft != null && !selectedDraft.currentStudent())) {
                throw new AppException(ErrorCode.GRADING_VERSION_CONFLICT);
            }
        }

        // Check the drafts under the same class lock as resubmission before writing grades.
        for (DraftGrade draft : applicableDrafts) {
            requireCurrentDraft(assignmentId, draft);
        }
        publishGrade(assignment, studentId, score, feedback);
        for (DraftGrade draft : applicableDrafts) {
            if (!draft.studentId().equals(studentId)) {
                publishGrade(assignment, draft.studentId(), draft.score(), draft.feedback());
            }
            gradeJdbc.update("delete from grade_drafts where assignment_id=? and student_id=?", assignmentId, draft.studentId());
        }
        return getAssignmentSubmissions(assignmentId, lecturerId);
    }

    private List<DraftGrade> loadDrafts(UUID assignmentId, UUID classId, UUID studentId) {
        return gradeJdbc.query("""
                select draft.student_id, draft.score, draft.feedback, draft.submission_id, draft.submitted_at,
                       draft.snapshot_captured, draft.revision,
                       exists (select 1 from class_members member
                               where member.class_id = ? and member.student_id = draft.student_id) as current_student
                from grade_drafts draft
                where draft.assignment_id = ?
                  and draft.student_id = coalesce(cast(? as uuid), draft.student_id)
                order by draft.student_id
                """, (rs, row) -> {
            var submittedAt = rs.getTimestamp("submitted_at");
            return new DraftGrade(rs.getObject("student_id", UUID.class), rs.getDouble("score"), rs.getString("feedback"),
                    rs.getObject("submission_id", UUID.class), submittedAt == null ? null : submittedAt.toInstant(),
                    rs.getBoolean("snapshot_captured"), rs.getObject("revision", UUID.class), rs.getBoolean("current_student"));
        }, classId, assignmentId, studentId);
    }

    private void requireCurrentDraft(UUID assignmentId, DraftGrade draft) {
        var current = submissionRepository.findByAssignmentIdAndStudentId(assignmentId, draft.studentId());
        if (draft.revision() == null || !draft.snapshotCaptured()
                || !Objects.equals(draft.submissionId(), current.map(Submission::getId).orElse(null))
                || !Objects.equals(draft.submittedAt(), current.map(Submission::getSubmittedAt).orElse(null))) {
            throw new AppException(ErrorCode.GRADING_VERSION_CONFLICT,
                    "Bài nộp đã thay đổi hoặc bản nháp chưa được xác nhận. Vui lòng xem lại bài và lưu nháp mới trước khi công bố.");
        }
    }

    private static String submissionVersion(UUID assignmentId, UUID studentId, Submission submission) {
        String revision = submission == null ? "not-submitted"
                : submission.getId() + "\n" + submission.getSubmittedAt() + "\n" + submission.getFileUrl();
        return hashVersion(assignmentId + "\n" + studentId + "\n" + revision);
    }

    private static String draftVersion(DraftGrade draft) {
        return draft == null ? "none" : Objects.toString(draft.revision(), "unreviewed");
    }

    private static String currentDraftsVersion(List<DraftGrade> drafts) {
        return hashVersion(drafts.stream()
                .filter(DraftGrade::currentStudent)
                .map(DraftGrade::versionKey)
                .collect(Collectors.joining("\n")));
    }

    private static String draftBatchVersion(UUID assignmentId, UUID studentId, String currentDraftsVersion, DraftGrade selectedDraft) {
        // Include the selected student's draft even when the student has left the class.
        String extraDraft = selectedDraft != null && !selectedDraft.currentStudent() ? selectedDraft.versionKey() : "";
        return hashVersion(assignmentId + "\n" + studentId + "\n" + currentDraftsVersion + "\n" + extraDraft);
    }

    private static String hashVersion(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    private void publishGrade(Assignment assignment, UUID studentId, double score, String feedback) {
        Submission submission = submissionRepository.findByAssignmentIdAndStudentId(assignment.getId(), studentId)
                .orElseGet(() -> {
                    User student = userRepository.findById(studentId).orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
                    if (student.getRole() != Role.ROLE_STUDENT) throw new AppException(ErrorCode.FORBIDDEN);
                    classAccess.requireCurrentStudent(assignment.getCourseClass().getId(), studentId);
                    return Submission.builder().assignment(assignment).student(student)
                            .fileUrl("graded-by-lecturer").submittedAt(Instant.now().truncatedTo(ChronoUnit.MICROS)).build();
                });
        boolean changed = !Objects.equals(submission.getScore(), score)
                || !Objects.equals(submission.getFeedback(), feedback);
        if (changed) submission.setGradeNotificationPending(true);
        submission.setScore(score);
        submission.setFeedback(feedback);
        Submission saved = submissionRepository.save(submission);
        Submission effective = saved == null ? submission : saved;
        if (effective.isGradeNotificationPending() && notificationService != null && effective.getId() != null
                && notificationService.notifyGrade(effective.getStudent().getEmail(), assignment.getCourseClass().getId(), effective.getId())) {
            // The intent and this managed entity update commit together. Failed acceptance stays retryable.
            effective.setGradeNotificationPending(false);
        }
    }

    @Transactional
    public AssignmentDetailResponse submitAssignment(UUID assignmentId, UUID studentId, SubmitAssignmentRequest request) {
        if (request == null || request.getFileUrl() == null || request.getFileUrl().isBlank()) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Vui lòng chọn tệp bài nộp");
        }

        UUID classId = assignmentRepository.findClassIdByAssignmentId(assignmentId)
                .orElseThrow(() -> new AppException(ErrorCode.ASSIGNMENT_NOT_FOUND));
        CourseClass course = courseClassRepository.findForUpdateById(classId)
                .orElseThrow(() -> new AppException(ErrorCode.ASSIGNMENT_NOT_FOUND));
        Assignment assignment = assignmentRepository.findById(assignmentId)
                .orElseThrow(() -> new AppException(ErrorCode.ASSIGNMENT_NOT_FOUND));
        classAccess.requireCurrentStudent(classId, studentId);
        User student = userRepository.findById(studentId)
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
        if (student.getRole() != Role.ROLE_STUDENT) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        if (course.getStatus() == ClassStatus.ARCHIVED) {
            throw new AppException(ErrorCode.CLASS_ARCHIVED);
        }

        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        Optional<Submission> existingOpt = submissionRepository.findByAssignmentIdAndStudentId(assignmentId, studentId);
        Instant previous = existingOpt.map(Submission::getSubmittedAt).orElse(null);
        if (previous != null && !now.isAfter(previous)) {
            now = previous.plus(1, ChronoUnit.MICROS);
        }
        String fileUrl = fileAccess.attachManagedFile(request.getFileUrl(), studentId, Set.of("assignments", "submissions"),
                existingOpt.map(Submission::getFileUrl).orElse(null));
        Submission submission;
        if (existingOpt.isPresent()) {
            submission = existingOpt.get();
            submission.setFileUrl(fileUrl);
            submission.setSubmittedAt(now);
        } else {
            submission = Submission.builder()
                    .id(UUID.randomUUID())
                    .assignment(assignment)
                    .student(student)
                    .fileUrl(fileUrl)
                    .submittedAt(now)
                    .build();
        }

        Submission saved = submissionRepository.save(submission);
        Submission effective = saved != null ? saved : submission;

        if (notificationService != null && course.getLecturer() != null)
            notificationService.notifyUser(course.getLecturer().getEmail(), course.getId(),
                "Bài nộp mới: " + assignment.getTitle(), student.getFullName() + " đã nộp bài.",
                Map.of("type", "SUBMISSION", "assignmentId", assignmentId.toString()));
        return buildAssignmentDetailResponse(assignment, Optional.of(effective));
    }

    private AssignmentSubmissionListResponse.SubmissionItem buildSubmissionItem(
            Assignment assignment,
            User student,
            Submission sub,
            Map<String, String> filenames
    ) {
        boolean submitted = sub != null;
        boolean late = submitted
                && sub.getSubmittedAt() != null
                && assignment.getDeadline() != null
                && sub.getSubmittedAt().isAfter(assignment.getDeadline());

        String fullName = student != null ? student.getFullName() : "";
        return AssignmentSubmissionListResponse.SubmissionItem.builder()
                .submissionId(sub != null ? sub.getId() : null)
                .studentId(student != null ? student.getId() : null)
                .submissionVersion(submissionVersion(assignment.getId(), student.getId(), sub))
                .studentName(fullName)
                .studentCode(student.getStudentId())
                .avatarInitial(ClassService.extractLecturerInitial(fullName))
                .submitted(submitted)
                .late(late)
                .submittedAt(sub != null && sub.getSubmittedAt() != null ? sub.getSubmittedAt().toString() : null)
                .fileUrl(sub != null ? sub.getFileUrl() : null)
                .fileName(sub == null || sub.getFileUrl() == null ? null : filenames.get(sub.getFileUrl()))
                .score(sub != null ? sub.getScore() : null)
                .feedback(sub != null ? sub.getFeedback() : null)
                .build();
    }

    private Instant parseDeadline(String rawDeadline) {
        if (rawDeadline == null || rawDeadline.isBlank()) {
            return Instant.now().plus(7, ChronoUnit.DAYS);
        }
        String trimmed = rawDeadline.trim();
        try {
            return Instant.parse(trimmed);
        } catch (Exception ignored) {
        }
        try {
            return OffsetDateTime.parse(trimmed).toInstant();
        } catch (Exception ignored) {
        }
        try {
            return LocalDateTime.parse(trimmed).atZone(VN_ZONE).toInstant();
        } catch (Exception ignored) {
        }
        try {
            return LocalDateTime.parse(trimmed, LEGACY_ANDROID_DEADLINE).atZone(VN_ZONE).toInstant();
        } catch (Exception ignored) {
        }
        try {
            return LocalDateTime.parse(trimmed, DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"))
                    .atZone(VN_ZONE)
                    .toInstant();
        } catch (Exception ignored) {
        }
        try {
            return LocalDate.parse(trimmed).atTime(23, 59, 59).atZone(VN_ZONE).toInstant();
        } catch (Exception ignored) {
        }
        try {
            return LocalDate.parse(trimmed, DateTimeFormatter.ofPattern("dd/MM/yyyy"))
                    .atTime(23, 59, 59)
                    .atZone(VN_ZONE)
                    .toInstant();
        } catch (Exception ignored) {
        }
        return Instant.now().plus(7, ChronoUnit.DAYS);
    }

    private AssignmentDetailResponse buildAssignmentDetailResponse(Assignment assignment, Optional<Submission> subOpt) {
        CourseClass cc = assignment.getCourseClass();
        UUID classId = cc != null ? cc.getId() : null;
        String classCode = cc != null ? cc.getCode() : "";
        String className = cc != null ? cc.getName() : "";
        String lecturerName = (cc != null && cc.getLecturer() != null) ? cc.getLecturer().getFullName() : "";
        String deadlineStr = assignment.getDeadline() != null ? assignment.getDeadline().toString() : "";

        boolean submitted = subOpt.isPresent();
        String submittedFileUrl = subOpt.map(Submission::getFileUrl).orElse(null);
        String submittedAt = subOpt
                .filter(s -> s.getSubmittedAt() != null)
                .map(s -> s.getSubmittedAt().toString())
                .orElse(null);
        Double score = subOpt.map(Submission::getScore).orElse(null);
        String feedback = subOpt.map(Submission::getFeedback).orElse(null);

        return AssignmentDetailResponse.builder()
                .id(assignment.getId())
                .classId(classId)
                .classCode(classCode)
                .className(className)
                .lecturerName(lecturerName)
                .title(assignment.getTitle())
                .description(assignment.getDescription())
                .deadline(deadlineStr)
                .attachmentUrl(assignment.getAttachmentUrl())
                .attachmentFileName(fileAccess == null ? null : fileAccess.displayNameForLinkedFile(assignment.getAttachmentUrl()))
                .submittedFileName(fileAccess == null ? null : fileAccess.displayNameForLinkedFile(submittedFileUrl))
                .submitted(submitted)
                .submittedFileUrl(submittedFileUrl)
                .submittedAt(submittedAt)
                .score(score)
                .feedback(feedback)
                .build();
    }
}
