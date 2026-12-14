package vn.edu.uit.edulens.service;

import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.dto.response.admin.AdminAttendanceSessionDetailResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminAttendanceSessionItem;
import vn.edu.uit.edulens.dto.response.admin.AdminAttendanceSummaryResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminSemesterPageResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminSessionAttendeeItem;
import vn.edu.uit.edulens.dto.response.admin.AdminStudentAbsenceAlertItem;
import vn.edu.uit.edulens.dto.response.admin.LowAttendanceClassSummary;
import vn.edu.uit.edulens.entity.AttendanceRecord;
import vn.edu.uit.edulens.entity.AttendanceSession;
import vn.edu.uit.edulens.entity.ClassMember;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.AttendanceStatus;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.entity.enums.SessionStatus;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.AttendanceRecordRepository;
import vn.edu.uit.edulens.repository.AttendanceSessionRepository;
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import vn.edu.uit.edulens.repository.CourseClassRepository;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class AdminAttendanceService {

    private static final Duration STALE_THRESHOLD = Duration.ofHours(2);

    private final CourseClassRepository classes;
    private final AttendanceSessionRepository sessions;
    private final AttendanceRecordRepository records;
    private final ClassMemberRepository members;
    private final Clock clock;
    private final AttendanceSummaryService attendanceSummary;

    public AdminAttendanceService(
            CourseClassRepository classes,
            AttendanceSessionRepository sessions,
            AttendanceRecordRepository records,
            ClassMemberRepository members,
            Clock clock,
            AttendanceSummaryService attendanceSummary
    ) {
        this.classes = classes;
        this.sessions = sessions;
        this.records = records;
        this.members = members;
        this.clock = clock;
        this.attendanceSummary = attendanceSummary;
    }

    @Transactional(readOnly = true)
    public AdminAttendanceSummaryResponse getSummary(String semester) {
        return getSummary(semester, null);
    }

    @Transactional(readOnly = true)
    public AdminAttendanceSummaryResponse getSummary(String semester, UUID semesterId) {
        List<CourseClass> scopedClasses = AdminQuery.findScopedClasses(classes, semester, semesterId);
        List<String> availableSemesters = classes.findAvailableSemesters();
        if (scopedClasses.isEmpty()) {
            return new AdminAttendanceSummaryResponse(0L, 0L, 0L, 0L, 0L, null, 0L, 0L, availableSemesters);
        }

        List<UUID> classIds = scopedClasses.stream().map(CourseClass::getId).toList();
        var now = clock.instant();
        var summary = attendanceSummary.load(classIds, now);
        Instant staleCutoff = now.minus(STALE_THRESHOLD);
        long openSessionCount = sessions.countByCourseClassIdInAndStatus(classIds, SessionStatus.OPEN);
        long staleOpenSessionCount = sessions.countByCourseClassIdInAndStatusAndCreatedAtLessThanEqual(
                classIds, SessionStatus.OPEN, staleCutoff);

        List<AttendanceSessionRepository.ClosedAttendanceTotals> closedTotals =
                sessions.summarizeClosedAttendance(classIds);
        long closedSessionCount = closedTotals.stream()
                .mapToLong(AttendanceSessionRepository.ClosedAttendanceTotals::getClosedSessionCount)
                .sum();
        long overallPresentCount = closedTotals.stream()
                .mapToLong(AttendanceSessionRepository.ClosedAttendanceTotals::getPresentCount)
                .sum();
        long overallExpectedCount = closedTotals.stream()
                .mapToLong(AttendanceSessionRepository.ClosedAttendanceTotals::getExpectedCount)
                .sum();
        Double overallAttendanceRate = overallExpectedCount == 0L
                ? null
                : roundOneDecimal(overallPresentCount, overallExpectedCount);

        long lowAttendanceClassCount = buildLowAttendanceAlerts(scopedClasses, summary).size();
        long highAbsenceStudentCount = scopedClasses.stream()
                .filter(course -> course.getStatus() == ClassStatus.ACTIVE)
                .map(course -> summary.courses().get(course.getId()))
                .mapToLong(result -> result.roster().stream()
                        .filter(member -> result.summary(member.getStudent().getId()).exceedsAbsenceThreshold())
                        .count())
                .sum();

        return new AdminAttendanceSummaryResponse(
                openSessionCount,
                staleOpenSessionCount,
                closedSessionCount,
                overallPresentCount,
                overallExpectedCount,
                overallAttendanceRate,
                lowAttendanceClassCount,
                highAbsenceStudentCount,
                availableSemesters,
                summary.total(null)
        );
    }

    @Transactional(readOnly = true)
    public AdminSemesterPageResponse<AdminAttendanceSessionItem> listSessions(
            String q, String semester, UUID classId, SessionStatus status, int page, int size
    ) {
        return listSessions(q, semester, null, classId, status, page, size);
    }

    @Transactional(readOnly = true)
    public AdminSemesterPageResponse<AdminAttendanceSessionItem> listSessions(
            String q, String semester, UUID semesterId, UUID classId, SessionStatus status, int page, int size
    ) {
        Pageable validated = AdminQuery.page(page, size, "createdAt");
        Pageable paging = PageRequest.of(validated.getPageNumber(), validated.getPageSize());

        Page<AttendanceSession> resultPage = sessions.findAll(
                buildSessionSpec(q, semester, semesterId, classId, status), paging);
        Instant now = clock.instant();
        List<AdminAttendanceSessionItem> hydrated = hydrateSessionItems(resultPage.getContent(), now);
        Page<AdminAttendanceSessionItem> mapped = new PageImpl<>(
                hydrated, paging, resultPage.getTotalElements());

        return AdminSemesterPageResponse.from(mapped, classes.findAvailableSemesters());
    }

    List<AdminAttendanceSessionItem> hydrateSessionItems(List<AttendanceSession> rows, Instant now) {
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<UUID, AttendanceSessionRepository.SessionAttendanceTotals> closedBySession = new HashMap<>();
        List<UUID> closedIds = rows.stream()
                .filter(s -> s.getStatus() == SessionStatus.CLOSED)
                .map(AttendanceSession::getId)
                .toList();
        if (!closedIds.isEmpty()) {
            sessions.summarizeClosedAttendanceBySessionIds(closedIds)
                    .forEach(item -> closedBySession.put(item.getSessionId(), item));
        }

        Map<UUID, Long> openPresentBySession = new HashMap<>();
        Map<UUID, Long> openMemberCountByClass = new HashMap<>();
        List<AttendanceSession> openRows = rows.stream()
                .filter(s -> s.getStatus() == SessionStatus.OPEN)
                .toList();
        if (!openRows.isEmpty()) {
            List<UUID> openIds = openRows.stream().map(AttendanceSession::getId).toList();
            records.countPresentMembersBySessionIds(openIds)
                    .forEach(item -> openPresentBySession.put(item.getSessionId(), item.getPresentCount()));

            List<UUID> openClassIds = openRows.stream()
                    .map(s -> s.getCourseClass().getId())
                    .distinct()
                    .toList();
            members.countByClassIds(openClassIds)
                    .forEach(item -> openMemberCountByClass.put(item.getClassId(), item.getMemberCount()));
        }

        return rows.stream().map(session -> {
            if (session.getStatus() == SessionStatus.CLOSED) {
                var totals = closedBySession.get(session.getId());
                long present = totals != null ? totals.getPresentCount() : 0L;
                long expected = totals != null ? totals.getExpectedCount() : 0L;
                return toSessionItem(session, present, expected, false);
            }
            long present = openPresentBySession.getOrDefault(session.getId(), 0L);
            long expected = openMemberCountByClass.getOrDefault(session.getCourseClass().getId(), 0L);
            return toSessionItem(session, present, expected, isStale(session, now));
        }).toList();
    }

    @Transactional(readOnly = true)
    public AdminAttendanceSessionDetailResponse getSessionDetail(UUID id) {
        AttendanceSession session = sessions.findWithClassAndLecturerById(id)
                .orElseThrow(() -> new AppException(ErrorCode.SESSION_NOT_FOUND));
        CourseClass course = session.getCourseClass();

        List<ClassMember> allMembers = members.findWithStudentByCourseClassId(course.getId());
        List<ClassMember> eligibleMembers = allMembers.stream()
                .filter(m -> m.getStudent() != null)
                .filter(m -> session.getStatus() != SessionStatus.CLOSED
                        || (m.getJoinedAt() != null && session.getCreatedAt() != null
                        && !m.getJoinedAt().isAfter(session.getCreatedAt())))
                .sorted(Comparator.comparing((ClassMember m) -> m.getStudent().getFullName(),
                                Comparator.nullsLast(String::compareToIgnoreCase))
                        .thenComparing(m -> m.getStudent().getId()))
                .toList();

        List<AttendanceRecord> sessionRecords = records.findWithStudentBySessionId(id);
        Map<UUID, AttendanceRecord> recordsByStudent = new HashMap<>();
        for (AttendanceRecord record : sessionRecords) {
            if (record.getStudent() != null) {
                recordsByStudent.put(record.getStudent().getId(), record);
            }
        }

        List<AdminSessionAttendeeItem> attendees;
        if (session.getOccurrenceKey() != null && session.getStatus() == SessionStatus.CLOSED) {
            Map<UUID, Instant> joinedDates = allMembers.stream().filter(m -> m.getJoinedAt() != null)
                    .collect(java.util.stream.Collectors.toMap(m -> m.getStudent().getId(), ClassMember::getJoinedAt));
            attendees = sessionRecords.stream()
                    .sorted(Comparator.comparing((AttendanceRecord r) -> r.getStudent().getFullName(),
                                    Comparator.nullsLast(String::compareToIgnoreCase))
                            .thenComparing(r -> r.getStudent().getId()))
                    .map(record -> toAttendeeItem(record.getStudent(), joinedDates.get(record.getStudent().getId()),
                            record, session))
                    .toList();
        } else {
            attendees = eligibleMembers.stream()
                    .map(member -> toAttendeeItem(member.getStudent(), member.getJoinedAt(),
                            recordsByStudent.get(member.getStudent().getId()), session))
                    .toList();
        }

        long expectedCount = attendees.size();
        long presentCount = attendees.stream().filter(a -> "PRESENT".equals(a.status())).count();
        long absentCount = expectedCount - presentCount;
        Double rate = expectedCount == 0L ? null : roundOneDecimal(presentCount, expectedCount);

        return new AdminAttendanceSessionDetailResponse(
                session.getId(),
                course.getId(),
                course.getCode(),
                course.getName(),
                course.getSemester(),
                course.getRoom(),
                course.getLecturer() != null ? course.getLecturer().getFullName() : "",
                session.getStatus(),
                session.getCreatedAt(),
                session.getClosedAt(),
                presentCount,
                expectedCount,
                absentCount,
                rate,
                isStale(session, clock.instant()),
                session.getWifiBssid(),
                session.getLatitude(),
                session.getLongitude(),
                session.getRadiusMeters(),
                attendees
        );
    }

    @Transactional(readOnly = true)
    public AdminSemesterPageResponse<LowAttendanceClassSummary> listLowAttendanceClasses(
            String semester, int page, int size
    ) {
        return listLowAttendanceClasses(semester, null, page, size);
    }

    @Transactional(readOnly = true)
    public AdminSemesterPageResponse<LowAttendanceClassSummary> listLowAttendanceClasses(
            String semester, UUID semesterId, int page, int size
    ) {
        Pageable paging = PageRequest.of(
                AdminQuery.page(page, size, "code").getPageNumber(),
                AdminQuery.page(page, size, "code").getPageSize());

        List<CourseClass> scopedClasses = AdminQuery.findScopedClasses(classes, semester, semesterId);
        List<CourseClass> activeClasses = scopedClasses.stream()
                .filter(c -> c.getStatus() == ClassStatus.ACTIVE)
                .toList();
        List<String> availableSemesters = classes.findAvailableSemesters();

        if (activeClasses.isEmpty()) {
            return AdminSemesterPageResponse.from(Page.empty(paging), availableSemesters);
        }

        return AdminSemesterPageResponse.from(page(lowAttendanceAlerts(activeClasses, clock.instant()), paging),
                availableSemesters);
    }

    List<LowAttendanceClassSummary> lowAttendanceAlerts(List<CourseClass> activeClasses, Instant now) {
        var summary = attendanceSummary.load(activeClasses.stream().map(CourseClass::getId).toList(), now);
        return buildLowAttendanceAlerts(activeClasses, summary);
    }

    @Transactional(readOnly = true)
    public AdminSemesterPageResponse<AdminStudentAbsenceAlertItem> listHighAbsenceStudents(
            String q, String semester, UUID classId, int page, int size
    ) {
        return listHighAbsenceStudents(q, semester, null, classId, page, size);
    }

    @Transactional(readOnly = true)
    public AdminSemesterPageResponse<AdminStudentAbsenceAlertItem> listHighAbsenceStudents(
            String q, String semester, UUID semesterId, UUID classId, int page, int size
    ) {
        Pageable paging = AdminQuery.page(page, size, "studentId");
        var activeClasses = AdminQuery.findScopedClasses(classes, semester, semesterId).stream()
                .filter(course -> course.getStatus() == ClassStatus.ACTIVE)
                .filter(course -> classId == null || classId.equals(course.getId()))
                .toList();
        List<AdminStudentAbsenceAlertItem> alerts = highAbsenceStudents(q, activeClasses, clock.instant());
        return AdminSemesterPageResponse.from(page(alerts, paging), classes.findAvailableSemesters());
    }

    List<AdminStudentAbsenceAlertItem> highAbsenceStudents(String q, List<CourseClass> activeClasses, Instant now) {
        var snapshot = attendanceSummary.load(activeClasses.stream().map(CourseClass::getId).toList(), now);
        String term = q == null ? "" : q.strip().toLowerCase(java.util.Locale.ROOT);
        List<AdminStudentAbsenceAlertItem> alerts = new ArrayList<>();
        for (var course : activeClasses) {
            var result = snapshot.courses().get(course.getId());
            for (var member : result.roster()) {
                var student = member.getStudent();
                if (!term.isEmpty() && java.util.stream.Stream.of(student.getFullName(), student.getEmail(),
                                student.getStudentId(), course.getCode(), course.getName())
                        .filter(java.util.Objects::nonNull)
                        .noneMatch(value -> value.toLowerCase(java.util.Locale.ROOT).contains(term))) {
                    continue;
                }
                var summary = result.summary(student.getId());
                if (summary.exceedsAbsenceThreshold()) {
                    alerts.add(new AdminStudentAbsenceAlertItem(student.getId(), student.getFullName(), student.getEmail(),
                            AdminClassQueryService.normalizeCode(student.getStudentId()), course.getId(), course.getCode(),
                            course.getName(), course.getSemester(), summary.presentCount(), summary.plannedExpectedCount(),
                            summary.recordedAbsentCount(), summary.absenceRate(), summary));
                }
            }
        }
        alerts.sort(Comparator.comparingDouble((AdminStudentAbsenceAlertItem alert) ->
                        (double) alert.absentCount() / alert.eligibleSessionCount()).reversed()
                .thenComparing(Comparator.comparingLong(AdminStudentAbsenceAlertItem::absentCount).reversed())
                .thenComparing(AdminStudentAbsenceAlertItem::fullName, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(AdminStudentAbsenceAlertItem::classCode, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(AdminStudentAbsenceAlertItem::studentId)
                .thenComparing(AdminStudentAbsenceAlertItem::classId));
        return alerts;
    }

    private static <T> Page<T> page(List<T> items, Pageable paging) {
        int start = (int) Math.min(paging.getOffset(), items.size());
        int end = Math.min(start + paging.getPageSize(), items.size());
        return new PageImpl<>(items.subList(start, end), paging, items.size());
    }

    Specification<AttendanceSession> buildSessionSpec(
            String q, String semester, UUID semesterId, UUID classId, SessionStatus status
    ) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            Join<AttendanceSession, CourseClass> courseJoin = root.join("courseClass", JoinType.INNER);
            Join<CourseClass, User> lecturerJoin = courseJoin.join("lecturer", JoinType.LEFT);

            if (q != null && !q.isBlank()) {
                String pattern = AdminQuery.likePattern(q);
                predicates.add(cb.or(
                        cb.like(cb.lower(courseJoin.get("code")), pattern, '!'),
                        cb.like(cb.lower(courseJoin.get("name")), pattern, '!'),
                        cb.like(cb.lower(cb.coalesce(lecturerJoin.get("fullName"), "")), pattern, '!')
                ));
            }
            AdminQuery.addSemesterFilter(predicates, courseJoin, cb, semester, semesterId);
            if (classId != null) {
                predicates.add(cb.equal(courseJoin.get("id"), classId));
            }
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }

            if (query.getResultType() != Long.class && query.getResultType() != long.class) {
                query.orderBy(
                        cb.asc(cb.selectCase()
                                .when(cb.equal(root.get("status"), SessionStatus.OPEN), 0)
                                .otherwise(1)),
                        cb.desc(root.get("createdAt")),
                        cb.desc(root.get("id"))
                );
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    private AdminAttendanceSessionItem toSessionItem(
            AttendanceSession session, long present, long expected, boolean stale
    ) {
        CourseClass course = session.getCourseClass();
        return new AdminAttendanceSessionItem(
                session.getId(),
                course.getId(),
                course.getCode(),
                course.getName(),
                course.getSemester(),
                course.getLecturer() != null ? course.getLecturer().getFullName() : "",
                session.getStatus(),
                session.getCreatedAt(),
                session.getClosedAt(),
                present,
                expected,
                expected == 0L ? null : roundOneDecimal(present, expected),
                stale
        );
    }

    private AdminSessionAttendeeItem toAttendeeItem(
            User student, Instant joinedAt, AttendanceRecord record, AttendanceSession session
    ) {
        boolean present = record != null && record.getStatus() == AttendanceStatus.PRESENT;
        return new AdminSessionAttendeeItem(
                student.getId(),
                student.getFullName(),
                student.getEmail(),
                AdminClassQueryService.normalizeCode(student.getStudentId()),
                joinedAt,
                present ? "PRESENT" : "ABSENT",
                record == null ? null : record.getSource(),
                present ? record.getScannedAt() : null,
                present ? record.getDeviceId() : null,
                present ? record.getVerifiedBssid() : null,
                present ? computeDistanceMeters(session, record) : null
        );
    }

    static List<LowAttendanceClassSummary> buildLowAttendanceAlerts(
            List<CourseClass> courses, AttendanceSummaryService.Snapshot snapshot
    ) {
        List<LowAttendanceClassSummary> alerts = new ArrayList<>();
        for (CourseClass course : courses) {
            if (course.getStatus() != ClassStatus.ACTIVE) continue;
            var summary = snapshot.forClass(course.getId());
            if (!summary.exceedsAbsenceThreshold()) continue;
            alerts.add(new LowAttendanceClassSummary(course.getId(), course.getCode(), course.getName(),
                    course.getLecturer() == null ? "" : course.getLecturer().getFullName(),
                    summary.closedSessionCount(), summary.presentCount(), summary.expectedCount(), summary.rate(),
                    summary.absenceRate(), summary));
        }
        alerts.sort(Comparator.comparingDouble((LowAttendanceClassSummary alert) ->
                        (double) alert.attendanceSummary().recordedAbsentCount()
                                / alert.attendanceSummary().plannedExpectedCount()).reversed()
                .thenComparing(Comparator.comparingLong(LowAttendanceClassSummary::closedSessionCount).reversed())
                .thenComparing(LowAttendanceClassSummary::classCode, String.CASE_INSENSITIVE_ORDER));
        return alerts;
    }

    private boolean isStale(AttendanceSession session, Instant now) {
        return session.getStatus() == SessionStatus.OPEN
                && session.getCreatedAt() != null
                && !session.getCreatedAt().isAfter(now.minus(STALE_THRESHOLD));
    }

    private static Double computeDistanceMeters(AttendanceSession session, AttendanceRecord record) {
        if (session.getLatitude() == null || session.getLongitude() == null
                || record.getLatitude() == null || record.getLongitude() == null) {
            return null;
        }
        double meters = AttendanceService.calculateHaversineMeters(
                session.getLatitude(), session.getLongitude(),
                record.getLatitude(), record.getLongitude());
        return Math.round(meters * 10.0) / 10.0;
    }

    private static double roundOneDecimal(long numerator, long denominator) {
        return Math.round(1000.0 * numerator / denominator) / 10.0;
    }
}
