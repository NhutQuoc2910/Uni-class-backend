package vn.edu.uit.edulens.service;

import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.dto.response.LiveAttendanceSessionResponse;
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
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class AdminAttendanceService {

    private static final Duration STALE_THRESHOLD = Duration.ofHours(2);

    private final CourseClassRepository classes;
    private final AttendanceSessionRepository sessions;
    private final AttendanceRecordRepository records;
    private final ClassMemberRepository members;
    private final AttendanceService attendanceService;
    private final Clock clock;

    @Autowired
    public AdminAttendanceService(
            CourseClassRepository classes,
            AttendanceSessionRepository sessions,
            AttendanceRecordRepository records,
            ClassMemberRepository members,
            AttendanceService attendanceService
    ) {
        this(classes, sessions, records, members, attendanceService, Clock.system(ZoneId.of("Asia/Ho_Chi_Minh")));
    }

    AdminAttendanceService(
            CourseClassRepository classes,
            AttendanceSessionRepository sessions,
            AttendanceRecordRepository records,
            ClassMemberRepository members,
            AttendanceService attendanceService,
            Clock clock
    ) {
        this.classes = classes;
        this.sessions = sessions;
        this.records = records;
        this.members = members;
        this.attendanceService = attendanceService;
        this.clock = clock;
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
        List<UUID> activeClassIds = scopedClasses.stream()
                .filter(c -> c.getStatus() == ClassStatus.ACTIVE)
                .map(CourseClass::getId)
                .toList();
        Map<UUID, CourseClass> classMap = scopedClasses.stream()
                .collect(Collectors.toMap(CourseClass::getId, Function.identity()));

        Instant staleCutoff = clock.instant().minus(STALE_THRESHOLD);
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

        long lowAttendanceClassCount = buildLowAttendanceAlerts(closedTotals, classMap).size();
        long highAbsenceStudentCount = activeClassIds.isEmpty()
                ? 0L
                : members.countHighAbsenceStudentsByActiveClassIds(activeClassIds);

        return new AdminAttendanceSummaryResponse(
                openSessionCount,
                staleOpenSessionCount,
                closedSessionCount,
                overallPresentCount,
                overallExpectedCount,
                overallAttendanceRate,
                lowAttendanceClassCount,
                highAbsenceStudentCount,
                availableSemesters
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

    @Transactional
    public AdminAttendanceSessionItem closeSession(UUID sessionId) {
        AttendanceSession session = sessions.findForUpdateById(sessionId)
                .orElseThrow(() -> new AppException(ErrorCode.SESSION_NOT_FOUND));

        if (session.getStatus() != SessionStatus.CLOSED) {
            AttendanceService.markClosed(session, clock.instant());
            attendanceService.freezeRoster(session);
            AttendanceSession saved = sessions.saveAndFlush(session);
            session = saved != null ? saved : session;
            LiveAttendanceSessionResponse payload = attendanceService.toLiveSessionResponse(session);
            attendanceService.broadcastLiveSessionAfterCommit(session.getId(), payload);
        }

        var totals = sessions.summarizeClosedAttendanceBySessionIds(List.of(session.getId()))
                .stream().findFirst().orElse(null);
        long present = totals != null ? totals.getPresentCount() : 0L;
        long expected = totals != null ? totals.getExpectedCount() : 0L;
        return toSessionItem(session, present, expected, false);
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

        Map<UUID, CourseClass> classMap = activeClasses.stream()
                .collect(Collectors.toMap(CourseClass::getId, Function.identity()));
        List<UUID> activeClassIds = activeClasses.stream().map(CourseClass::getId).toList();
        List<AttendanceSessionRepository.ClosedAttendanceTotals> closedTotals =
                sessions.summarizeClosedAttendance(activeClassIds);

        List<LowAttendanceClassSummary> alerts = buildLowAttendanceAlerts(closedTotals, classMap);
        int fromIndex = (int) Math.min((long) paging.getPageNumber() * paging.getPageSize(), alerts.size());
        int toIndex = Math.min(fromIndex + paging.getPageSize(), alerts.size());
        Page<LowAttendanceClassSummary> pageResult = new PageImpl<>(
                alerts.subList(fromIndex, toIndex), paging, alerts.size());
        return AdminSemesterPageResponse.from(pageResult, availableSemesters);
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
        Pageable validated = AdminQuery.page(page, size, "studentId");
        Pageable paging = PageRequest.of(validated.getPageNumber(), validated.getPageSize());
        List<String> availableSemesters = classes.findAvailableSemesters();

        List<UUID> activeClassIds = AdminQuery.findScopedClasses(classes, semester, semesterId).stream()
                .filter(c -> c.getStatus() == ClassStatus.ACTIVE)
                .filter(c -> classId == null || classId.equals(c.getId()))
                .map(CourseClass::getId)
                .toList();
        if (activeClassIds.isEmpty()) {
            return AdminSemesterPageResponse.from(Page.empty(paging), availableSemesters);
        }

        String pattern = (q == null || q.isBlank()) ? "" : AdminQuery.likePattern(q);
        Page<AdminStudentAbsenceAlertItem> result = members
                .findHighAbsenceStudents(activeClassIds, pattern, paging)
                .map(this::toStudentAbsenceAlertItem);
        return AdminSemesterPageResponse.from(result, availableSemesters);
    }

    AdminStudentAbsenceAlertItem toStudentAbsenceAlertItem(ClassMemberRepository.HighAbsenceStudentProjection row) {
        long eligible = row.getEligibleSessionCount();
        long present = row.getPresentCount();
        long absent = Math.max(0L, eligible - present);
        return new AdminStudentAbsenceAlertItem(
                row.getStudentId(),
                row.getFullName(),
                row.getEmail(),
                AdminClassQueryService.normalizeCode(row.getStudentCode()),
                row.getClassId(),
                row.getClassCode(),
                row.getClassName(),
                row.getSemester(),
                present,
                eligible,
                absent,
                eligible == 0L ? null : roundOneDecimal(absent, eligible)
        );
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

    List<LowAttendanceClassSummary> buildLowAttendanceAlerts(
            List<AttendanceSessionRepository.ClosedAttendanceTotals> closedTotals,
            Map<UUID, CourseClass> classMap
    ) {
        return closedTotals.stream()
                .map(row -> {
                    CourseClass course = classMap.get(row.getClassId());
                    if (course == null || course.getStatus() != ClassStatus.ACTIVE) {
                        return null;
                    }
                    long expected = row.getExpectedCount();
                    long present = row.getPresentCount();
                    long absent = Math.max(0L, expected - present);
                    if (row.getClosedSessionCount() < 1 || !isAbsenceWarning(absent, expected)) {
                        return null;
                    }
                    return new LowAttendanceClassSummary(
                            course.getId(),
                            course.getCode(),
                            course.getName(),
                            course.getLecturer() != null ? course.getLecturer().getFullName() : "",
                            row.getClosedSessionCount(),
                            present,
                            expected,
                            roundOneDecimal(present, expected),
                            roundOneDecimal(absent, expected)
                    );
                })
                .filter(java.util.Objects::nonNull)
                .sorted(Comparator
                        .comparingDouble((LowAttendanceClassSummary c) ->
                                (double) Math.max(0L, c.expectedCount() - c.presentCount()) / c.expectedCount())
                        .reversed()
                        .thenComparing(Comparator.comparingLong(LowAttendanceClassSummary::closedSessionCount).reversed())
                        .thenComparing(LowAttendanceClassSummary::classCode, String.CASE_INSENSITIVE_ORDER))
                .toList();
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

    private static boolean isAbsenceWarning(long absentCount, long expectedCount) {
        return expectedCount > 0 && 5L * absentCount > expectedCount;
    }

    private static double roundOneDecimal(long numerator, long denominator) {
        return Math.round(1000.0 * numerator / denominator) / 10.0;
    }
}
