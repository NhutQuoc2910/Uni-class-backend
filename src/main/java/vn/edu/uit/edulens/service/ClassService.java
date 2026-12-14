package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.dto.request.CreateMaterialRequest;
import vn.edu.uit.edulens.dto.response.*;
import vn.edu.uit.edulens.entity.*;
import vn.edu.uit.edulens.entity.enums.AttendanceStatus;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.entity.enums.SessionStatus;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.*;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class ClassService {
    private final CourseClassRepository courseClassRepository;
    private final ClassMemberRepository classMemberRepository;
    private final MaterialRepository materialRepository;
    private final AssignmentRepository assignmentRepository;
    private final SubmissionRepository submissionRepository;
    private final AttendanceSessionRepository attendanceSessionRepository;
    private final AttendanceRecordRepository attendanceRecordRepository;
    private final ClassAccessService classAccess;
    private final FileAccessService fileAccess;
    private final Clock clock;

    @org.springframework.beans.factory.annotation.Autowired
    private NotificationService notificationService;

    @org.springframework.beans.factory.annotation.Autowired
    private ScheduleExceptionRepository scheduleExceptions;

    @org.springframework.beans.factory.annotation.Autowired
    private ClassScheduleRepository classScheduleRepository;

    public void setNotificationService(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @Transactional(readOnly = true)
    public List<CourseClassItem> getClasses(UUID userId, Role role) {
        return getClasses(userId, role, null);
    }

    @Transactional(readOnly = true)
    public List<CourseClassItem> getClasses(UUID userId, Role role, UUID semesterId) {
        Instant now = clock.instant();
        List<CourseClass> ownClasses = role == Role.ROLE_STUDENT
                ? classMemberRepository.findByStudentId(userId).stream().map(ClassMember::getCourseClass).toList()
                : courseClassRepository.findByLecturerId(userId);
        return ownClasses.stream()
                .filter(Objects::nonNull)
                .filter(course -> semesterId == null || (course.getAcademicSemester() != null
                        && semesterId.equals(course.getAcademicSemester().getId())))
                .map(course -> buildCourseClassItem(course, userId, role, now))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ClassMemberItemResponse> getClassMembers(UUID classId, UUID lecturerId) {
        CourseClass cc = courseClassRepository.findById(classId)
                .orElseThrow(() -> new AppException(ErrorCode.CLASS_NOT_FOUND));
        classAccess.requireLecturer(cc, lecturerId);

        List<ClassMember> members = classMemberRepository.findByCourseClassId(classId);
        List<AttendanceSession> sessions = attendanceSessionRepository.findByCourseClassIdOrderByCreatedAtDesc(classId);
        List<Assignment> assignments = assignmentRepository.findByCourseClassIdOrderByDeadlineAsc(classId);

        List<ClassMemberItemResponse> result = new ArrayList<>();
        Instant attendanceNow = Instant.now();
        int totalAssignments = assignments != null ? assignments.size() : 0;

        if (members == null) {
            return result;
        }

        for (ClassMember member : members) {
            User student = member.getStudent();
            if (student == null) continue;

            int presentSessions = 0;
            int totalSessions = 0;
            if (sessions != null) {
                for (AttendanceSession session : sessions) {
                    if (session.getStatus() != SessionStatus.CLOSED) continue;
                    Optional<AttendanceRecord> recOpt =
                            attendanceRecordRepository.findBySessionIdAndStudentId(session.getId(), student.getId());
                    if (recOpt.isEmpty() && (session.isOpenAt(attendanceNow) || session.getOccurrenceKey() != null)) {
                        continue;
                    }
                    totalSessions++;
                    if (recOpt.isPresent() && recOpt.get().getStatus() == AttendanceStatus.PRESENT) {
                        presentSessions++;
                    }
                }
            }
            int absentSessions = Math.max(0, totalSessions - presentSessions);
            int attendanceRate = totalSessions > 0
                    ? (int) Math.round((presentSessions * 100.0) / totalSessions)
                    : 0;

            int submittedAssignments = 0;
            double scoreSum = 0.0;
            int gradedCount = 0;
            List<ClassMemberItemResponse.MemberAssignmentSummary> recentAssignments = new ArrayList<>();

            if (assignments != null) {
                for (Assignment a : assignments) {
                    Optional<Submission> subOpt =
                            submissionRepository.findByAssignmentIdAndStudentId(a.getId(), student.getId());
                    boolean submitted = subOpt.isPresent();
                    if (submitted) {
                        submittedAssignments++;
                    }
                    Double score = subOpt.map(Submission::getScore).orElse(null);
                    if (score != null) {
                        scoreSum += score;
                        gradedCount++;
                    }
                    String submittedAt = subOpt
                            .filter(s -> s.getSubmittedAt() != null)
                            .map(s -> s.getSubmittedAt().toString())
                            .orElse(null);

                    recentAssignments.add(ClassMemberItemResponse.MemberAssignmentSummary.builder()
                            .assignmentId(a.getId())
                            .title(a.getTitle())
                            .deadline(a.getDeadline() != null ? a.getDeadline().toString() : "")
                            .submitted(submitted)
                            .submittedAt(submittedAt)
                            .score(score)
                            .build());
                }
            }

            Double averageScore = gradedCount > 0
                    ? Math.round((scoreSum / gradedCount) * 10.0) / 10.0
                    : null;

            result.add(ClassMemberItemResponse.builder()
                    .studentId(student.getId())
                    .fullName(student.getFullName())
                    .email(student.getEmail())
                    .studentCode(student.getStudentId())
                    .avatarInitial(extractLecturerInitial(student.getFullName()))
                    .attendanceRate(attendanceRate)
                    .absentSessions(absentSessions)
                    .totalSessions(totalSessions)
                    .submittedAssignments(submittedAssignments)
                    .totalAssignments(totalAssignments)
                    .averageScore(averageScore)
                    .recentAssignments(recentAssignments)
                    .build());
        }

        return result;
    }

    @Transactional
    public ClassDetailResponse.MaterialItem createMaterial(UUID classId, UUID lecturerId, CreateMaterialRequest request) {
        if (request == null
                || request.getTitle() == null || request.getTitle().isBlank()
                || request.getFileUrl() == null || request.getFileUrl().isBlank()) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Vui lòng nhập tiêu đề và nội dung/đường dẫn tài liệu");
        }

        CourseClass cc = courseClassRepository.findForUpdateById(classId)
                .orElseThrow(() -> new AppException(ErrorCode.CLASS_NOT_FOUND));
        classAccess.requireLecturer(cc, lecturerId);

        if (cc.getStatus() == ClassStatus.ARCHIVED) {
            throw new AppException(ErrorCode.CLASS_ARCHIVED);
        }

        String fileType;
        if (Boolean.TRUE.equals(request.getUrgentAnnouncement())) {
            fileType = "URGENT_ANNOUNCEMENT";
        } else if (request.getFileType() != null && !request.getFileType().isBlank()) {
            fileType = request.getFileType().trim().toUpperCase(Locale.ROOT);
        } else {
            fileType = "PDF";
        }

        boolean isUrgentAnn = "URGENT_ANNOUNCEMENT".equals(fileType);
        boolean isAnnouncement = "ANNOUNCEMENT".equals(fileType) || isUrgentAnn;
        String value = request.getFileUrl().trim();
        String fileUrl = isAnnouncement ? value : fileAccess.attachManagedFile(value, lecturerId, Set.of("materials"));

        Material material = Material.builder()
                .id(UUID.randomUUID())
                .courseClass(cc)
                .title(request.getTitle().trim())
                .fileUrl(fileUrl)
                .fileType(fileType)
                .createdAt(Instant.now())
                .build();

        Material saved = materialRepository.save(material);
        Material effective = saved != null ? saved : material;

        if (!isAnnouncement && notificationService != null) {
            notificationService.notifyClassStudents(classId, "Tài liệu mới: " + effective.getTitle(),
                    "Giảng viên vừa tải lên tài liệu: " + effective.getTitle(),
                    Map.of("type", "MATERIAL", "materialId", effective.getId().toString()));
        }
        if (isAnnouncement && notificationService != null) {
            try {
                String notifTitle = isUrgentAnn
                        ? "Thông báo khẩn: " + effective.getTitle()
                        : "Thông báo mới: " + effective.getTitle();
                String content = effective.getFileUrl() != null ? effective.getFileUrl() : "";
                String notifBody = content.isBlank() ? "Lớp " + cc.getCode() + " - " + cc.getName() : content;
                notificationService.notifyClassStudents(
                        classId,
                        notifTitle,
                        notifBody,
                        Map.of(
                                "type", isUrgentAnn ? "URGENT_ANNOUNCEMENT" : "ANNOUNCEMENT",
                                "classId", classId.toString(),
                                "materialId", effective.getId().toString(),
                                "className", cc.getName(),
                                "title", notifTitle,
                                "body", notifBody,
                                "content", content
                        )
                );
            } catch (Exception e) {
                log.warn("Failed to notify students of announcement: {}", e.getMessage());
            }
        }

        return new ClassDetailResponse.MaterialItem(
                effective.getId(),
                effective.getTitle(),
                effective.getFileUrl(),
                effective.getFileType() != null ? effective.getFileType() : "PDF",
                effective.getCreatedAt() != null ? effective.getCreatedAt().toString() : Instant.now().toString()
        );
    }

    @Transactional
    public void deleteMaterial(UUID classId, UUID materialId, UUID lecturerId) {
        CourseClass cc = courseClassRepository.findForUpdateById(classId)
                .orElseThrow(() -> new AppException(ErrorCode.CLASS_NOT_FOUND));
        classAccess.requireLecturer(cc, lecturerId);

        Material material = materialRepository.findById(materialId)
                .orElseThrow(() -> new AppException(ErrorCode.INVALID_INPUT, "Không tìm thấy tài liệu"));

        if (material.getCourseClass() == null || !material.getCourseClass().getId().equals(classId)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }

        materialRepository.delete(material);
    }

    @Transactional(readOnly = true)
    public ClassStatisticsResponse getClassStatistics(UUID classId, UUID lecturerId) {
        CourseClass cc = courseClassRepository.findById(classId)
                .orElseThrow(() -> new AppException(ErrorCode.CLASS_NOT_FOUND));
        classAccess.requireLecturer(cc, lecturerId);

        List<ClassMemberItemResponse> members = getClassMembers(classId, lecturerId);
        int enrolledCount = members.size();

        List<ClassMemberItemResponse> warningStudents = new ArrayList<>();
        int plannedSessions = plannedSessionCount(classId);
        List<AttendanceSession> actualSessions = attendanceSessionRepository.findByCourseClassIdOrderByCreatedAtDesc(classId);
        int completed = actualSessions == null ? 0 : (int) actualSessions.stream()
                .filter(s -> s.getStatus() == SessionStatus.CLOSED)
                .count();
        int recorded = 0;
        int present = 0;
        List<Double> allScores = new ArrayList<>();

        for (ClassMemberItemResponse m : members) {
            recorded += m.getTotalSessions();
            present += m.getTotalSessions() - m.getAbsentSessions();
            boolean exceedsAbsenceThreshold = plannedSessions > 0 && m.getAbsentSessions() * 5L > plannedSessions;
            if (exceedsAbsenceThreshold) {
                warningStudents.add(m);
            }

            if (m.getRecentAssignments() != null && !m.getRecentAssignments().isEmpty()) {
                for (ClassMemberItemResponse.MemberAssignmentSummary summary : m.getRecentAssignments()) {
                    if (summary.getScore() != null) {
                        allScores.add(summary.getScore());
                    }
                }
            } else if (m.getAverageScore() != null) {
                allScores.add(m.getAverageScore());
            }
        }

        int classAttendanceRate = recorded > 0 ? (int) Math.round(present * 100.0 / recorded) : 0;

        double averageScore = 0.0;
        if (!allScores.isEmpty()) {
            double sum = 0.0;
            for (Double s : allScores) {
                sum += s;
            }
            averageScore = Math.round((sum / allScores.size()) * 10.0) / 10.0;
        }

        int[] bucketCounts = new int[6];
        for (Double score : allScores) {
            if (score == null) continue;
            double v = Math.max(0.0, Math.min(10.0, score));
            if (v < 2.0) {
                bucketCounts[0]++;
            } else if (v < 4.0) {
                bucketCounts[1]++;
            } else if (v < 6.0) {
                bucketCounts[2]++;
            } else if (v < 8.0) {
                bucketCounts[3]++;
            } else if (v < 9.0) {
                bucketCounts[4]++;
            } else {
                bucketCounts[5]++;
            }
        }

        String[] labels = {"0-2", "2-4", "4-6", "6-8", "8-9", "9-10"};
        int totalScores = allScores.size();
        List<ClassStatisticsResponse.ScoreBucket> scoreDistribution = new ArrayList<>();
        for (int i = 0; i < labels.length; i++) {
            int pct = totalScores > 0 ? (int) Math.round((bucketCounts[i] * 100.0) / totalScores) : 0;
            scoreDistribution.add(ClassStatisticsResponse.ScoreBucket.builder()
                    .label(labels[i])
                    .count(bucketCounts[i])
                    .percentage(pct)
                    .build());
        }

        String statusStr = cc.getStatus() != null ? cc.getStatus().name() : ClassStatus.ACTIVE.name();

        return ClassStatisticsResponse.builder()
                .classId(cc.getId())
                .classCode(cc.getCode())
                .className(cc.getName())
                .semester(cc.getSemester())
                .status(statusStr)
                .enrolledCount(enrolledCount)
                .attendanceRate(classAttendanceRate)
                .plannedSessions(plannedSessions)
                .completedAttendanceSessions(completed)
                .recordedAttendanceCount(recorded)
                .scoredCount(totalScores)
                .warningAbsentCount(warningStudents.size())
                .averageScore(averageScore)
                .warningStudents(warningStudents)
                .scoreDistribution(scoreDistribution)
                .build();
    }

    // Count weekly occurrences arithmetically; never allocate one entry per week.
    int plannedSessionCount(UUID classId) {
        List<ClassSchedule> schedules = classScheduleRepository == null ? List.of() : classScheduleRepository.findByCourseClassId(classId);
        Map<UUID, ClassSchedule> byId = new java.util.HashMap<>();
        long count = 0;
        if (schedules != null) for (ClassSchedule schedule : schedules) {
            if (schedule.getStartDate() == null || schedule.getEndDate() == null || schedule.getDayOfWeek() == null
                    || schedule.getDayOfWeek() < 1 || schedule.getDayOfWeek() > 7
                    || schedule.getEndDate().isBefore(schedule.getStartDate())) continue;
            if (byId.putIfAbsent(schedule.getId(), schedule) != null) continue;
            long offset = Math.floorMod(schedule.getDayOfWeek() - schedule.getStartDate().getDayOfWeek().getValue(), 7);
            long span = java.time.temporal.ChronoUnit.DAYS.between(schedule.getStartDate(), schedule.getEndDate());
            if (offset <= span) count += 1 + (span - offset) / 7;
        }
        Set<String> adjustments = new java.util.HashSet<>();
        if (scheduleExceptions != null) for (ScheduleException e : scheduleExceptions.findByCourseClassIdOrderByOriginalDateDesc(classId)) {
            if (e.getStatus() != vn.edu.uit.edulens.entity.enums.ScheduleExceptionStatus.PUBLISHED) continue;
            if (e.getExceptionType() == vn.edu.uit.edulens.entity.enums.ScheduleExceptionType.CANCELLED && e.getClassSchedule() != null) {
                ClassSchedule schedule = byId.get(e.getClassSchedule().getId());
                java.time.LocalDate date = e.getOriginalDate();
                if (schedule != null && date != null && !date.isBefore(schedule.getStartDate()) && !date.isAfter(schedule.getEndDate())
                        && date.getDayOfWeek().getValue() == schedule.getDayOfWeek()
                        && adjustments.add("cancel/" + schedule.getId() + "/" + date)) count--;
            } else if (e.getExceptionType() == vn.edu.uit.edulens.entity.enums.ScheduleExceptionType.MAKEUP
                    && adjustments.add("makeup/" + e.getId())) count++;
        }
        return (int) Math.min(Integer.MAX_VALUE, Math.max(0, count));
    }

    @Transactional(readOnly = true)
    public ClassDetailResponse getClassDetail(UUID classId, UUID userId, Role role) {
        CourseClass cc = courseClassRepository.findById(classId)
                .orElseThrow(() -> new AppException(ErrorCode.CLASS_NOT_FOUND));
        classAccess.requireClassRead(cc, userId, role);

        Instant now = clock.instant();
        int enrolledCount = (int) classMemberRepository.countByCourseClassId(classId);
        String lecturerName = cc.getLecturer() != null ? cc.getLecturer().getFullName() : "";

        // 1. Materials
        List<Material> materialEntities = materialRepository.findByCourseClassIdOrderByCreatedAtDesc(classId);
        List<ClassDetailResponse.MaterialItem> materials = new ArrayList<>();
        for (Material m : materialEntities) {
            String fileType = normalizedMaterialType(m.getFileType());
            if (isAnnouncementType(fileType)) continue;
            materials.add(new ClassDetailResponse.MaterialItem(
                    m.getId(),
                    m.getTitle(),
                    m.getFileUrl(),
                    m.getFileType() != null ? m.getFileType() : "PDF",
                    m.getCreatedAt() != null ? m.getCreatedAt().toString() : ""
            ));
        }

        // 2. Assignments & Announcements
        List<Assignment> assignmentEntities = assignmentRepository.findByCourseClassIdOrderByDeadlineAsc(classId);
        List<ClassDetailResponse.ClassAssignmentItem> assignments = new ArrayList<>();
        List<ClassDetailResponse.AnnouncementItem> announcements = new ArrayList<>();

        for (Assignment a : assignmentEntities) {
            Optional<Submission> subOpt = role == Role.ROLE_STUDENT
                    ? submissionRepository.findByAssignmentIdAndStudentId(a.getId(), userId)
                    : Optional.empty();
            boolean submitted = subOpt.isPresent();
            Double score = subOpt.map(Submission::getScore).orElse(null);
            String feedback = subOpt.map(Submission::getFeedback).orElse(null);
            String dueDateStr = a.getDeadline() != null ? a.getDeadline().toString() : "";

            assignments.add(new ClassDetailResponse.ClassAssignmentItem(
                    a.getId(),
                    a.getTitle(),
                    a.getDescription(),
                    dueDateStr,
                    a.getAttachmentUrl(),
                    submitted,
                    score,
                    feedback
            ));

            boolean dueSoon = a.getDeadline() != null
                    && a.getDeadline().isAfter(now)
                    && a.getDeadline().isBefore(now.plus(72, ChronoUnit.HOURS));
            boolean urgent = dueSoon && !submitted;
            String annTitle = urgent ? "Nhắc hạn nộp: " + a.getTitle() : "Bài tập: " + a.getTitle();
            String annContent = a.getDescription() != null && !a.getDescription().isBlank()
                    ? a.getDescription()
                    : "Hạn nộp: " + dueDateStr;
            String annCreatedAt = a.getCreatedAt() != null ? a.getCreatedAt().toString() : dueDateStr;

            announcements.add(new ClassDetailResponse.AnnouncementItem(
                    "assign-" + a.getId(),
                    annTitle,
                    annContent,
                    annCreatedAt,
                    urgent,
                    !submitted
            ));
        }

        for (Material m : materialEntities) {
            String fileType = normalizedMaterialType(m.getFileType());
            boolean isUrgentAnn = "URGENT_ANNOUNCEMENT".equals(fileType);
            boolean isAnn = isAnnouncementType(fileType);
            String annTitle = isAnn ? m.getTitle() : "Tài liệu mới: " + m.getTitle();
            String annContent = isAnn
                    ? m.getFileUrl()
                    : "Giảng viên đã đăng tải tài liệu học tập mới (" + fileType + ").";
            announcements.add(new ClassDetailResponse.AnnouncementItem(
                    "mat-" + m.getId(),
                    annTitle,
                    annContent,
                    m.getCreatedAt() != null ? m.getCreatedAt().toString() : "",
                    isUrgentAnn,
                    isUrgentAnn
            ));
        }

        // 3. Attendance Sessions & Records
        List<AttendanceSession> sessions = attendanceSessionRepository.findByCourseClassIdOrderByCreatedAtDesc(classId);
        List<ClassDetailResponse.AttendanceSessionRecordItem> attendanceRecords = new ArrayList<>();
        List<ClassDetailResponse.AnnouncementItem> openSessionAnnouncements = new ArrayList<>();
        int presentCount = 0;
        int absentCount = 0;

        for (int i = 0; i < sessions.size(); i++) {
            AttendanceSession s = sessions.get(i);
            int sessionNumber = sessions.size() - i;
            String dateStr = s.getCreatedAt() != null ? s.getCreatedAt().toString() : "";

            Optional<AttendanceRecord> recordOpt = attendanceRecordRepository.findBySessionIdAndStudentId(s.getId(), userId);
            if (role == Role.ROLE_STUDENT && s.getOccurrenceKey() != null
                    && s.getStatus() == SessionStatus.CLOSED && recordOpt.isEmpty()) {
                continue;
            }
            boolean isPresent = recordOpt.isPresent() && recordOpt.get().getStatus() == AttendanceStatus.PRESENT;
            boolean open = s.isOpenAt(now);
            String status = isPresent ? "PRESENT" : recordOpt.isEmpty() && open ? "PENDING" : "ABSENT";
            String scannedAt = isPresent && recordOpt.get().getScannedAt() != null
                    ? recordOpt.get().getScannedAt().toString()
                    : null;

            if (isPresent) {
                presentCount++;
            } else if ("ABSENT".equals(status)) {
                absentCount++;
            }

            if (s.getOccurrenceKey() != null && open) {
                openSessionAnnouncements.add(new ClassDetailResponse.AnnouncementItem(
                        "att-" + s.getId(),
                        "Điểm danh đang mở: " + cc.getName(),
                        "Phiên điểm danh lớp " + cc.getCode() + " đang mở. Hãy mở Uni-Class để điểm danh.",
                        s.getCreatedAt() != null ? s.getCreatedAt().toString() : "",
                        true,
                        !isPresent
                ));
            }

            attendanceRecords.add(new ClassDetailResponse.AttendanceSessionRecordItem(
                    s.getId(),
                    sessionNumber,
                    dateStr,
                    status,
                    scannedAt,
                    recordOpt.map(AttendanceRecord::getSource).orElse(null)
            ));
        }

        announcements.addAll(0, openSessionAnnouncements);

        int totalSessions = attendanceRecords.size();
        int attendanceRate;
        if (role == Role.ROLE_LECTURER) {
            attendanceRate = closedClassAttendanceRate(classId);
        } else {
            int recordedSessions = presentCount + absentCount;
            attendanceRate = recordedSessions > 0
                    ? (int) Math.round((presentCount * 100.0) / recordedSessions)
                    : 0;
        }

        ClassDetailResponse resp = new ClassDetailResponse(
                cc.getId(),
                cc.getCode(),
                cc.getName(),
                cc.getSemester(),
                cc.getRoom(),
                lecturerName,
                null,
                enrolledCount,
                attendanceRate,
                presentCount,
                absentCount,
                totalSessions,
                announcements,
                materials,
                assignments,
                attendanceRecords
        );
        resp.setStatus(cc.getStatus() != null ? cc.getStatus().name() : "ACTIVE");
        resp.setEnrollment(ClassEnrollmentInfo.from(cc, now, role == Role.ROLE_STUDENT));
        return resp;
    }

    private static String normalizedMaterialType(String fileType) {
        return fileType == null ? "PDF" : fileType.trim().toUpperCase(Locale.ROOT);
    }

    private static boolean isAnnouncementType(String fileType) {
        return "ANNOUNCEMENT".equals(fileType) || "URGENT_ANNOUNCEMENT".equals(fileType);
    }

    @Transactional(readOnly = true)
    public ClassGradesResponse getClassGrades(UUID classId, UUID userId, Role role) {
        CourseClass cc = courseClassRepository.findById(classId)
                .orElseThrow(() -> new AppException(ErrorCode.CLASS_NOT_FOUND));
        classAccess.requireClassRead(cc, userId, role);
        UUID studentId = role == Role.ROLE_STUDENT ? userId : null;

        String lecturerName = cc.getLecturer() != null ? cc.getLecturer().getFullName() : "";
        String lecturerInitial = extractLecturerInitial(lecturerName);

        List<Assignment> assignments = assignmentRepository.findByCourseClassIdOrderByDeadlineAsc(classId);
        List<ClassGradesResponse.GradeItem> gradeItems = new ArrayList<>();

        double scoreSum = 0.0;
        int gradedCount = 0;

        for (Assignment a : assignments) {
            Optional<Submission> subOpt = studentId != null
                    ? submissionRepository.findByAssignmentIdAndStudentId(a.getId(), studentId)
                    : Optional.empty();
            boolean submitted = subOpt.isPresent();
            Double score = subOpt.map(Submission::getScore).orElse(null);
            String feedback = subOpt.map(Submission::getFeedback).orElse(null);
            String submittedAt = subOpt
                    .filter(s -> s.getSubmittedAt() != null)
                    .map(s -> s.getSubmittedAt().toString())
                    .orElse(null);

            if (score != null) {
                scoreSum += score;
                gradedCount++;
            }

            gradeItems.add(ClassGradesResponse.GradeItem.builder()
                    .assignmentId(a.getId())
                    .assignmentTitle(a.getTitle())
                    .submittedAt(submittedAt)
                    .submitted(submitted)
                    .score(score)
                    .feedback(feedback)
                    .lecturerName(lecturerName)
                    .lecturerInitial(lecturerInitial)
                    .build());
        }

        double averageScore = gradedCount > 0
                ? Math.round((scoreSum / gradedCount) * 10.0) / 10.0
                : 0.0;

        return ClassGradesResponse.builder()
                .classId(cc.getId())
                .classCode(cc.getCode())
                .className(cc.getName())
                .lecturerName(lecturerName)
                .averageScore(averageScore)
                .gradedCount(gradedCount)
                .totalAssignments(assignments.size())
                .grades(gradeItems)
                .build();
    }

    @Transactional(readOnly = true)
    public List<NotificationItemResponse> getNotifications(UUID userId, Role role) {
        Instant now = Instant.now();
        List<CourseClass> userClasses = new ArrayList<>();
        if (role == Role.ROLE_STUDENT) {
            List<ClassMember> memberships = classMemberRepository.findByStudentIdAndCourseClassStatus(userId, ClassStatus.ACTIVE);
            for (ClassMember member : memberships) {
                if (member.getCourseClass() != null) {
                    userClasses.add(member.getCourseClass());
                }
            }
        } else {
            userClasses.addAll(courseClassRepository.findByLecturerIdAndStatus(userId, ClassStatus.ACTIVE));
        }

        List<NotificationItemResponse> notifications = new ArrayList<>();
        List<NotificationItemResponse> openSessionNotifications = new ArrayList<>();

        for (CourseClass cc : userClasses) {
            List<AttendanceSession> sessions = attendanceSessionRepository.findByCourseClassIdOrderByCreatedAtDesc(cc.getId());
            if (sessions != null) {
                for (AttendanceSession s : sessions) {
                    if (s.getOccurrenceKey() != null && s.isOpenAt(now)) {
                        boolean isPresent = attendanceRecordRepository.findBySessionIdAndStudentId(s.getId(), userId)
                                .map(r -> r.getStatus() == AttendanceStatus.PRESENT)
                                .orElse(false);
                        openSessionNotifications.add(new NotificationItemResponse(
                                "att-" + s.getId(),
                                "Điểm danh đang mở: " + cc.getName(),
                                "Phiên điểm danh lớp " + cc.getCode() + " đang mở. Hãy mở Uni-Class để điểm danh.",
                                cc.getCode(),
                                s.getCreatedAt() != null ? s.getCreatedAt().toString() : "",
                                "URGENT",
                                !isPresent,
                                new NotificationTarget(NotificationTarget.Type.ATTENDANCE, cc.getId(), s.getId())
                        ));
                    }
                }
            }

            List<Assignment> assignments = assignmentRepository.findByCourseClassIdOrderByDeadlineAsc(cc.getId());
            for (Assignment a : assignments) {
                Optional<Submission> subOpt = role == Role.ROLE_STUDENT
                        ? submissionRepository.findByAssignmentIdAndStudentId(a.getId(), userId)
                        : Optional.empty();
                boolean submitted = subOpt.isPresent();

                if (subOpt.isPresent() && subOpt.get().getScore() != null) {
                    Submission sub = subOpt.get();
                    String feedbackPart = sub.getFeedback() != null && !sub.getFeedback().isBlank()
                            ? " · Nhận xét: " + sub.getFeedback()
                            : "";
                    notifications.add(new NotificationItemResponse(
                            "grade-" + sub.getId(),
                            "Có điểm mới: " + a.getTitle(),
                            "Điểm: " + sub.getScore() + feedbackPart,
                            cc.getCode(),
                            sub.getSubmittedAt() != null ? sub.getSubmittedAt().toString() : "",
                            "GRADE",
                            true,
                            new NotificationTarget(NotificationTarget.Type.ASSIGNMENT, cc.getId(), a.getId())
                    ));
                }

                boolean dueWithin72h = a.getDeadline() != null
                        && a.getDeadline().isAfter(now)
                        && a.getDeadline().isBefore(now.plus(72, ChronoUnit.HOURS));

                if (dueWithin72h && !submitted) {
                    notifications.add(new NotificationItemResponse(
                            "urgent-" + a.getId(),
                            "Sắp hết hạn: " + a.getTitle(),
                            "Lớp " + cc.getCode() + " - Hạn nộp: " + a.getDeadline().toString(),
                            cc.getCode(),
                            a.getCreatedAt() != null ? a.getCreatedAt().toString() : a.getDeadline().toString(),
                            "URGENT",
                            !submitted,
                            new NotificationTarget(NotificationTarget.Type.ASSIGNMENT, cc.getId(), a.getId())
                    ));
                } else {
                    String body = a.getDescription() != null && !a.getDescription().isBlank()
                            ? a.getDescription()
                            : "Lớp " + cc.getCode() + " - " + cc.getName();
                    notifications.add(new NotificationItemResponse(
                            "assign-" + a.getId(),
                            "Bài tập mới: " + a.getTitle(),
                            body,
                            cc.getCode(),
                            a.getCreatedAt() != null ? a.getCreatedAt().toString() : "",
                            "ASSIGNMENT",
                            !submitted,
                            new NotificationTarget(NotificationTarget.Type.ASSIGNMENT, cc.getId(), a.getId())
                    ));
                }
            }

            List<Material> materials = materialRepository.findByCourseClassIdOrderByCreatedAtDesc(cc.getId());
            for (Material m : materials) {
                String ft = m.getFileType() != null ? m.getFileType().trim() : "";
                boolean isUrgentAnn = "URGENT_ANNOUNCEMENT".equalsIgnoreCase(ft);
                boolean isAnn = isUrgentAnn || "ANNOUNCEMENT".equalsIgnoreCase(ft);
                if (isAnn) {
                    String annTitle = (isUrgentAnn ? "Thông báo khẩn: " : "Thông báo mới: ") + m.getTitle();
                    String annBody = (m.getFileUrl() != null && !m.getFileUrl().isBlank())
                            ? m.getFileUrl()
                            : ("Lớp " + cc.getCode() + " - " + cc.getName());
                    boolean isRecent = m.getCreatedAt() != null
                            && m.getCreatedAt().isAfter(now.minus(72, ChronoUnit.HOURS));
                    notifications.add(new NotificationItemResponse(
                            "mat-" + m.getId(),
                            annTitle,
                            annBody,
                            cc.getCode(),
                            m.getCreatedAt() != null ? m.getCreatedAt().toString() : "",
                            isUrgentAnn ? "URGENT" : "GENERAL",
                            isRecent,
                            new NotificationTarget(NotificationTarget.Type.ANNOUNCEMENT, cc.getId(), m.getId())
                    ));
                } else {
                    notifications.add(new NotificationItemResponse(
                            "mat-" + m.getId(),
                            "Tài liệu mới: " + m.getTitle(),
                            "Lớp " + cc.getCode() + " - " + cc.getName(),
                            cc.getCode(),
                            m.getCreatedAt() != null ? m.getCreatedAt().toString() : "",
                            "GENERAL",
                            false,
                            new NotificationTarget(NotificationTarget.Type.MATERIAL, cc.getId(), m.getId())
                    ));
                }
            }
        }

        notifications.addAll(0, openSessionNotifications);
        return notifications;
    }

    CourseClassItem buildCourseClassItem(CourseClass cc, UUID userId, Role role, Instant now) {
        int enrolled = (int) classMemberRepository.countByCourseClassId(cc.getId());
        int progress;
        if (role == Role.ROLE_STUDENT) {
            long closedSessions = attendanceSessionRepository.countEligibleClosedSessions(cc.getId(), userId);
            long presentSessions = closedSessions > 0
                    ? attendanceRecordRepository.countPresentInClosedSessionsByStudent(cc.getId(), userId)
                    : 0;
            progress = closedSessions > 0 ? (int) Math.round((presentSessions * 100.0) / closedSessions) : 0;
        } else {
            progress = closedClassAttendanceRate(cc.getId());
        }

        String lecturerName = cc.getLecturer() != null ? cc.getLecturer().getFullName() : "";
        String statusStr = cc.getStatus() != null ? cc.getStatus().name() : ClassStatus.ACTIVE.name();
        var item = new CourseClassItem(
                cc.getId(),
                cc.getCode(),
                cc.getName(),
                cc.getSemester(),
                cc.getRoom(),
                lecturerName,
                null,
                statusStr,
                progress,
                enrolled
        );
        item.setEnrollment(ClassEnrollmentInfo.from(cc, now, role == Role.ROLE_STUDENT));
        return item;
    }

    private int closedClassAttendanceRate(UUID classId) {
        return attendanceSessionRepository.summarizeClosedAttendance(List.of(classId)).stream()
                .findFirst().map(AttendanceSessionRepository.ClosedAttendanceTotals::getRate).orElse(0);
    }

    static String extractLecturerInitial(String fullName) {
        if (fullName == null || fullName.isBlank()) {
            return "GV";
        }
        String[] parts = fullName.trim().split("\\s+");
        String lastPart = parts[parts.length - 1];
        return !lastPart.isEmpty() ? lastPart.substring(0, 1).toUpperCase() : "GV";
    }
}
