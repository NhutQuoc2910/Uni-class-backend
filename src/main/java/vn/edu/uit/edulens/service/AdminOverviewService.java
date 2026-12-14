package vn.edu.uit.edulens.service;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.dto.response.admin.AdminOverviewResponse;
import vn.edu.uit.edulens.dto.response.admin.DailyAttendancePoint;
import vn.edu.uit.edulens.dto.response.admin.LowAttendanceClassSummary;
import vn.edu.uit.edulens.dto.response.admin.RecentSessionSummary;
import vn.edu.uit.edulens.dto.response.admin.ScheduleHeatmapCell;
import vn.edu.uit.edulens.dto.response.admin.WeeklyCountPoint;
import vn.edu.uit.edulens.entity.AttendanceSession;
import vn.edu.uit.edulens.entity.ClassSchedule;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.entity.enums.SessionStatus;
import vn.edu.uit.edulens.entity.enums.UserStatus;
import vn.edu.uit.edulens.repository.AssignmentRepository;
import vn.edu.uit.edulens.repository.AttendanceRecordRepository;
import vn.edu.uit.edulens.repository.AttendanceSessionRepository;
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import vn.edu.uit.edulens.repository.ClassScheduleRepository;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.MaterialRepository;
import vn.edu.uit.edulens.repository.SubmissionRepository;
import vn.edu.uit.edulens.repository.UserRepository;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class AdminOverviewService {

    private static final String LECTURER_GRADE_PLACEHOLDER = "graded-by-lecturer";
    private static final List<Role> MANAGED_ROLES = List.of(Role.ROLE_STUDENT, Role.ROLE_LECTURER);
    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter WEEK_LABEL_FORMAT = DateTimeFormatter.ofPattern("dd/MM");
    private static final int SPARKLINE_WEEKS = 6;
    private static final int TREND_DAYS = 14;
    private static final int MAX_LIST_ITEMS = 5;

    private final UserRepository users;
    private final CourseClassRepository classes;
    private final AssignmentRepository assignments;
    private final MaterialRepository materials;
    private final SubmissionRepository submissions;
    private final ClassMemberRepository members;
    private final AttendanceSessionRepository sessions;
    private final AttendanceRecordRepository records;
    private final ClassScheduleRepository schedules;
    private final Clock clock;
    private final AttendanceSummaryService attendanceSummary;

    public AdminOverviewService(
            UserRepository users,
            CourseClassRepository classes,
            AssignmentRepository assignments,
            MaterialRepository materials,
            SubmissionRepository submissions,
            ClassMemberRepository members,
            AttendanceSessionRepository sessions,
            AttendanceRecordRepository records,
            ClassScheduleRepository schedules,
            Clock clock,
            AttendanceSummaryService attendanceSummary
    ) {
        this.users = users;
        this.classes = classes;
        this.assignments = assignments;
        this.materials = materials;
        this.submissions = submissions;
        this.members = members;
        this.sessions = sessions;
        this.records = records;
        this.schedules = schedules;
        this.clock = clock;
        this.attendanceSummary = attendanceSummary;
    }

    @Transactional(readOnly = true)
    public AdminOverviewResponse getOverview() {
        return getOverview(null, null);
    }

    @Transactional(readOnly = true)
    public AdminOverviewResponse getOverview(String semester) {
        return getOverview(semester, null);
    }

    @Transactional(readOnly = true)
    public AdminOverviewResponse getOverview(String semester, UUID semesterId) {
        boolean hasSemesterFilter = semesterId != null || (semester != null && !semester.isBlank());
        Instant now = clock.instant();
        LocalDate today = now.atZone(VN_ZONE).toLocalDate();
        LocalDate currentWeekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate firstWeekStart = currentWeekStart.minusWeeks(SPARKLINE_WEEKS - 1L);
        Instant firstWeekInstant = firstWeekStart.atStartOfDay(VN_ZONE).toInstant();

        long studentCount = users.countByRoleAndArchivedAtIsNull(Role.ROLE_STUDENT);
        long lecturerCount = users.countByRoleAndArchivedAtIsNull(Role.ROLE_LECTURER);
        long userCount = studentCount + lecturerCount;
        long lockedUserCount = users.countByRoleInAndStatusAndArchivedAtIsNull(MANAGED_ROLES, UserStatus.LOCKED);
        long activeUserCount = Math.max(0L, userCount - lockedUserCount);
        List<WeeklyCountPoint> weeklyNewUsers = bucketByWeek(
                users.findUnarchivedCreatedAtByRoleSince(MANAGED_ROLES, firstWeekInstant),
                firstWeekStart
        );

        List<CourseClass> scopedClasses = AdminQuery.findScopedClasses(classes, semester, semesterId);
        long activeClassCount = scopedClasses.stream().filter(c -> c.getStatus() == ClassStatus.ACTIVE).count();
        long archivedClassCount = scopedClasses.size() - activeClassCount;
        long classCount = scopedClasses.size();

        if (scopedClasses.isEmpty()) {
            return new AdminOverviewResponse(
                    userCount, classCount, 0L, 0L,
                    studentCount, lecturerCount, activeUserCount, lockedUserCount,
                    activeClassCount, archivedClassCount, 0L,
                    weeklyNewUsers, emptyWeeklySeries(firstWeekStart),
                    null, 0L, 0L, 0L, 0L,
                    emptyTrend(today), emptyHeatmap(),
                    0L, 0L, 0L, 0L, null,
                    0L, 0L, 0L, null,
                    List.of(), 0L, List.of()
            );
        }

        List<UUID> classIds = scopedClasses.stream().map(CourseClass::getId).toList();
        List<UUID> activeClassIds = scopedClasses.stream()
                .filter(c -> c.getStatus() == ClassStatus.ACTIVE)
                .map(CourseClass::getId)
                .toList();
        Map<UUID, Long> memberCounts = members.countByClassIds(classIds).stream()
                .collect(Collectors.toMap(
                        ClassMemberRepository.ClassMemberCount::getClassId,
                        ClassMemberRepository.ClassMemberCount::getMemberCount
                ));

        List<AssignmentRepository.AssignmentSummary> assignmentRows = assignments.findSummariesByCourseClassIdIn(classIds);
        long assignmentCount = assignmentRows.size();
        long materialCount = materials.countByCourseClassIdIn(classIds);

        long submissionCount = submissions.countActualSubmissionsByClassIds(classIds, LECTURER_GRADE_PLACEHOLDER);
        long gradedFileSubmissionCount = submissions.countGradedActualSubmissionsByClassIds(classIds, LECTURER_GRADE_PLACEHOLDER);
        long ungradedSubmissionCount = Math.max(0L, submissionCount - gradedFileSubmissionCount);
        long directGradedCount = submissions.countDirectGradedByClassIds(classIds, LECTURER_GRADE_PLACEHOLDER);
        Double gradingRate = submissionCount == 0L ? null : roundOneDecimal(gradedFileSubmissionCount, submissionCount);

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
                : roundOneDecimal(enrolledSubmittedCount, expectedSubmissionCount);

        List<AttendanceSessionRepository.ClosedAttendanceTotals> closedTotals = sessions.summarizeClosedAttendance(classIds);
        long overallPresentCount = closedTotals.stream().mapToLong(AttendanceSessionRepository.ClosedAttendanceTotals::getPresentCount).sum();
        long overallExpectedCount = closedTotals.stream().mapToLong(AttendanceSessionRepository.ClosedAttendanceTotals::getExpectedCount).sum();
        long closedSessionCount = closedTotals.stream().mapToLong(AttendanceSessionRepository.ClosedAttendanceTotals::getClosedSessionCount).sum();
        long openSessionCount = sessions.countByCourseClassIdInAndStatus(classIds, SessionStatus.OPEN);
        Double overallAttendanceRate = overallExpectedCount == 0L ? null : roundOneDecimal(overallPresentCount, overallExpectedCount);

        var summary = attendanceSummary.load(classIds, now);
        List<LowAttendanceClassSummary> allAlerts = AdminAttendanceService.buildLowAttendanceAlerts(scopedClasses, summary);
        long lowAttendanceClassCount = allAlerts.size();
        List<LowAttendanceClassSummary> lowAttendanceClasses = allAlerts.stream().limit(MAX_LIST_ITEMS).toList();

        List<DailyAttendancePoint> attendanceTrend = buildAttendanceTrend(classIds, today, summary);
        List<ScheduleHeatmapCell> scheduleHeatmap = buildScheduleHeatmap(activeClassIds, hasSemesterFilter, today);
        List<RecentSessionSummary> recentSessions = buildRecentSessions(classIds, memberCounts);

        List<Instant> activityInstants = new ArrayList<>();
        assignmentRows.stream().map(AssignmentRepository.AssignmentSummary::getCreatedAt)
                .filter(Objects::nonNull)
                .filter(created -> !created.isBefore(firstWeekInstant))
                .forEach(activityInstants::add);
        activityInstants.addAll(sessions.findCreatedAtByCourseClassIdInAndCreatedAtGreaterThanEqual(classIds, firstWeekInstant));
        List<WeeklyCountPoint> weeklyActivities = bucketByWeek(activityInstants, firstWeekStart);

        return new AdminOverviewResponse(
                userCount, classCount, assignmentCount, submissionCount,
                studentCount, lecturerCount, activeUserCount, lockedUserCount,
                activeClassCount, archivedClassCount, materialCount,
                weeklyNewUsers, weeklyActivities,
                overallAttendanceRate, overallPresentCount, overallExpectedCount, closedSessionCount, openSessionCount,
                attendanceTrend, scheduleHeatmap,
                expectedSubmissionCount, enrolledSubmittedCount, onTimeSubmittedCount, lateSubmittedCount, submissionRate,
                gradedFileSubmissionCount, ungradedSubmissionCount, directGradedCount, gradingRate,
                recentSessions, lowAttendanceClassCount, lowAttendanceClasses, summary.total(null)
        );
    }

    private List<DailyAttendancePoint> buildAttendanceTrend(List<UUID> classIds, LocalDate today,
                                                          AttendanceSummaryService.Snapshot summary) {
        LocalDate startDate = today.minusDays(TREND_DAYS - 1L);
        Instant since = startDate.atStartOfDay(VN_ZONE).toInstant();
        List<AttendanceSessionRepository.SessionAttendanceTotals> rows =
                sessions.summarizeClosedAttendanceBySession(classIds, since);

        Map<LocalDate, long[]> buckets = new HashMap<>();
        for (AttendanceSessionRepository.SessionAttendanceTotals row : rows) {
            if (row.getCreatedAt() == null) {
                continue;
            }
            LocalDate day = row.getCreatedAt().atZone(VN_ZONE).toLocalDate();
            if (day.isBefore(startDate) || day.isAfter(today)) {
                continue;
            }
            long[] counts = buckets.computeIfAbsent(day, ignored -> new long[3]);
            counts[0] += 1L;
            counts[1] += row.getPresentCount();
            counts[2] += row.getExpectedCount();
        }

        List<DailyAttendancePoint> trend = new ArrayList<>(TREND_DAYS);
        for (int i = 0; i < TREND_DAYS; i++) {
            LocalDate day = startDate.plusDays(i);
            long[] counts = buckets.getOrDefault(day, new long[3]);
            Double rate = counts[2] == 0L ? null : roundOneDecimal(counts[1], counts[2]);
            trend.add(new DailyAttendancePoint(day.toString(), counts[0], counts[1], counts[2], rate, summary.on(day)));
        }
        return trend;
    }

    private List<ScheduleHeatmapCell> buildScheduleHeatmap(
            List<UUID> activeClassIds,
            boolean hasSemester,
            LocalDate today
    ) {
        if (activeClassIds.isEmpty()) {
            return emptyHeatmap();
        }
        List<ClassSchedule> classSchedules = schedules.findByCourseClassIdIn(activeClassIds);
        boolean includeAllForPastSemester = false;
        if (hasSemester) {
            Optional<LocalDate> latestEndDate = classSchedules.stream()
                    .map(ClassSchedule::getEndDate)
                    .filter(Objects::nonNull)
                    .max(LocalDate::compareTo);
            includeAllForPastSemester = latestEndDate.isPresent() && latestEndDate.get().isBefore(today);
        }

        Map<Integer, Set<UUID>> slotBuckets = new HashMap<>();
        for (ClassSchedule schedule : classSchedules) {
            if (schedule.getDayOfWeek() == null || schedule.getStartTime() == null || schedule.getCourseClass() == null) {
                continue;
            }
            int dayOfWeek = schedule.getDayOfWeek();
            if (dayOfWeek < 1 || dayOfWeek > 7) {
                continue;
            }
            if (!includeAllForPastSemester) {
                if (schedule.getStartDate() == null || schedule.getEndDate() == null
                        || schedule.getStartDate().isAfter(today) || schedule.getEndDate().isBefore(today)) {
                    continue;
                }
            }
            int slot = resolveScheduleSlot(schedule.getStartTime());
            int key = dayOfWeek * 10 + slot;
            slotBuckets.computeIfAbsent(key, ignored -> new HashSet<>()).add(schedule.getCourseClass().getId());
        }

        List<ScheduleHeatmapCell> cells = new ArrayList<>(35);
        for (int day = 1; day <= 7; day++) {
            for (int slot = 1; slot <= 5; slot++) {
                long count = slotBuckets.getOrDefault(day * 10 + slot, Set.of()).size();
                cells.add(new ScheduleHeatmapCell(day, slot, count));
            }
        }
        return cells;
    }

    private List<RecentSessionSummary> buildRecentSessions(List<UUID> classIds, Map<UUID, Long> memberCounts) {
        List<AttendanceSession> latest = sessions.findByCourseClassIdInOrderByCreatedAtDesc(
                classIds, PageRequest.of(0, MAX_LIST_ITEMS));
        if (latest.isEmpty()) {
            return List.of();
        }

        List<UUID> closedIds = latest.stream()
                .filter(s -> s.getStatus() == SessionStatus.CLOSED)
                .map(AttendanceSession::getId)
                .toList();
        Map<UUID, AttendanceSessionRepository.SessionAttendanceTotals> closedStats = closedIds.isEmpty()
                ? Map.of()
                : sessions.summarizeClosedAttendanceBySessionIds(closedIds).stream()
                        .collect(Collectors.toMap(
                                AttendanceSessionRepository.SessionAttendanceTotals::getSessionId,
                                Function.identity()
                        ));

        List<RecentSessionSummary> result = new ArrayList<>(latest.size());
        for (AttendanceSession session : latest) {
            CourseClass course = session.getCourseClass();
            UUID classId = course != null ? course.getId() : null;
            String classCode = course != null ? course.getCode() : "";
            String className = course != null ? course.getName() : "";
            String lecturerName = course != null && course.getLecturer() != null ? course.getLecturer().getFullName() : "";

            long present;
            long expected;
            if (session.getStatus() == SessionStatus.CLOSED) {
                AttendanceSessionRepository.SessionAttendanceTotals stat = closedStats.get(session.getId());
                present = stat != null ? stat.getPresentCount() : 0L;
                expected = stat != null ? stat.getExpectedCount() : 0L;
            } else {
                expected = classId != null ? memberCounts.getOrDefault(classId, 0L) : 0L;
                present = Math.min(expected, records.countPresentMembersInSession(session.getId()));
            }
            Double rate = expected == 0L ? null : roundOneDecimal(present, expected);
            result.add(new RecentSessionSummary(
                    session.getId(), classId, classCode, className, lecturerName,
                    session.getStatus(), session.getCreatedAt(), session.getClosedAt(),
                    present, expected, rate
            ));
        }
        return result;
    }

    private List<WeeklyCountPoint> bucketByWeek(List<Instant> instants, LocalDate firstWeekStart) {
        long[] counts = new long[SPARKLINE_WEEKS];
        LocalDate endExclusive = firstWeekStart.plusWeeks(SPARKLINE_WEEKS);
        for (Instant instant : instants) {
            if (instant == null) {
                continue;
            }
            LocalDate date = instant.atZone(VN_ZONE).toLocalDate();
            if (date.isBefore(firstWeekStart) || !date.isBefore(endExclusive)) {
                continue;
            }
            int weekIndex = (int) (java.time.temporal.ChronoUnit.DAYS.between(firstWeekStart, date) / 7L);
            if (weekIndex >= 0 && weekIndex < SPARKLINE_WEEKS) {
                counts[weekIndex]++;
            }
        }
        List<WeeklyCountPoint> series = new ArrayList<>(SPARKLINE_WEEKS);
        for (int i = 0; i < SPARKLINE_WEEKS; i++) {
            LocalDate weekStart = firstWeekStart.plusWeeks(i);
            series.add(new WeeklyCountPoint(weekStart.format(WEEK_LABEL_FORMAT), counts[i]));
        }
        return series;
    }

    private List<WeeklyCountPoint> emptyWeeklySeries(LocalDate firstWeekStart) {
        return bucketByWeek(List.of(), firstWeekStart);
    }

    private List<DailyAttendancePoint> emptyTrend(LocalDate today) {
        LocalDate startDate = today.minusDays(TREND_DAYS - 1L);
        List<DailyAttendancePoint> trend = new ArrayList<>(TREND_DAYS);
        for (int i = 0; i < TREND_DAYS; i++) {
            trend.add(new DailyAttendancePoint(startDate.plusDays(i).toString(), 0L, 0L, 0L, null));
        }
        return trend;
    }

    private List<ScheduleHeatmapCell> emptyHeatmap() {
        List<ScheduleHeatmapCell> cells = new ArrayList<>(35);
        for (int day = 1; day <= 7; day++) {
            for (int slot = 1; slot <= 5; slot++) {
                cells.add(new ScheduleHeatmapCell(day, slot, 0L));
            }
        }
        return cells;
    }

    private static int resolveScheduleSlot(LocalTime startTime) {
        if (startTime.isBefore(LocalTime.of(9, 30))) {
            return 1;
        }
        if (startTime.isBefore(LocalTime.of(12, 0))) {
            return 2;
        }
        if (startTime.isBefore(LocalTime.of(15, 0))) {
            return 3;
        }
        if (startTime.isBefore(LocalTime.of(17, 30))) {
            return 4;
        }
        return 5;
    }

    private static double roundOneDecimal(long numerator, long denominator) {
        return Math.round(1000.0 * numerator / denominator) / 10.0;
    }
}
