package vn.edu.uit.edulens.service;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;
import vn.edu.uit.edulens.dto.response.admin.AdminOverviewResponse;
import vn.edu.uit.edulens.dto.response.admin.DailyAttendancePoint;
import vn.edu.uit.edulens.dto.response.admin.LowAttendanceClassSummary;
import vn.edu.uit.edulens.dto.response.admin.ScheduleHeatmapCell;
import vn.edu.uit.edulens.entity.AttendanceSession;
import vn.edu.uit.edulens.entity.ClassSchedule;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.User;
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
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminOverviewServiceTest {

    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-11-30T09:00:00Z"), VN_ZONE);

    private UserRepository users;
    private CourseClassRepository classes;
    private AssignmentRepository assignments;
    private MaterialRepository materials;
    private SubmissionRepository submissions;
    private ClassMemberRepository members;
    private AttendanceSessionRepository sessions;
    private AttendanceRecordRepository records;
    private ClassScheduleRepository schedules;

    private AdminOverviewService createService() {
        users = mock(UserRepository.class);
        classes = mock(CourseClassRepository.class);
        assignments = mock(AssignmentRepository.class);
        materials = mock(MaterialRepository.class);
        submissions = mock(SubmissionRepository.class);
        members = mock(ClassMemberRepository.class);
        sessions = mock(AttendanceSessionRepository.class);
        records = mock(AttendanceRecordRepository.class);
        schedules = mock(ClassScheduleRepository.class);

        when(users.findUnarchivedCreatedAtByRoleSince(anyCollection(), any())).thenReturn(List.of());
        when(assignments.findSummariesByCourseClassIdIn(anyCollection())).thenReturn(List.of());
        when(members.countByClassIds(anyCollection())).thenReturn(List.of());
        var defaultStats = enrolledStats(0L, 0L);
        when(submissions.summarizeEnrolledActualSubmissionsByClassIds(anyCollection(), any())).thenReturn(defaultStats);
        when(sessions.summarizeClosedAttendance(anyCollection())).thenReturn(List.of());
        when(sessions.summarizeClosedAttendanceBySession(anyCollection(), any())).thenReturn(List.of());
        when(sessions.findByCourseClassIdInOrderByCreatedAtDesc(anyCollection(), any(Pageable.class))).thenReturn(List.of());
        when(sessions.findCreatedAtByCourseClassIdInAndCreatedAtGreaterThanEqual(anyCollection(), any())).thenReturn(List.of());
        when(schedules.findByCourseClassIdIn(anyList())).thenReturn(List.of());

        return new AdminOverviewService(
                users, classes, assignments, materials, submissions, members, sessions, records, schedules, FIXED_CLOCK);
    }

    @Test
    void keepsBackwardCompatibleCountsSeparatesDirectGradesAndHandlesZeroDenominators() {
        AdminOverviewService service = createService();
        CourseClass c1 = course(UUID.randomUUID(), "NT118", "HK1", ClassStatus.ACTIVE);
        when(users.countByRoleAndArchivedAtIsNull(Role.ROLE_STUDENT)).thenReturn(8L);
        when(users.countByRoleAndArchivedAtIsNull(Role.ROLE_LECTURER)).thenReturn(2L);
        when(users.countByRoleInAndStatusAndArchivedAtIsNull(anyCollection(), eq(UserStatus.LOCKED))).thenReturn(1L);
        when(classes.findAllWithLecturer()).thenReturn(List.of(c1));
        var summary1 = assignmentSummary(UUID.randomUUID(), c1.getId(), Instant.parse("2026-12-10T00:00:00Z"), Instant.parse("2026-11-28T00:00:00Z"));
        when(assignments.findSummariesByCourseClassIdIn(anyCollection())).thenReturn(List.of(summary1));
        when(materials.countByCourseClassIdIn(anyCollection())).thenReturn(5L);
        when(submissions.countActualSubmissionsByClassIds(anyCollection(), eq("graded-by-lecturer"))).thenReturn(0L);
        when(submissions.countGradedActualSubmissionsByClassIds(anyCollection(), eq("graded-by-lecturer"))).thenReturn(0L);
        when(submissions.countDirectGradedByClassIds(anyCollection(), eq("graded-by-lecturer"))).thenReturn(2L);

        AdminOverviewResponse result = service.getOverview();

        assertThat(result.userCount()).isEqualTo(10L);
        assertThat(result.studentCount()).isEqualTo(8L);
        assertThat(result.lecturerCount()).isEqualTo(2L);
        assertThat(result.activeUserCount()).isEqualTo(9L);
        assertThat(result.lockedUserCount()).isEqualTo(1L);
        assertThat(result.classCount()).isEqualTo(1L);
        assertThat(result.assignmentCount()).isEqualTo(1L);
        assertThat(result.materialCount()).isEqualTo(5L);
        assertThat(result.submissionCount()).isZero();
        assertThat(result.directGradedCount()).isEqualTo(2L);
        assertThat(result.overallAttendanceRate()).isNull();
        assertThat(result.submissionRate()).isNull();
        assertThat(result.gradingRate()).isNull();
    }

    @Test
    void submissionRateAndOpenSessionPresentCountIgnoreDroppedMembers() {
        AdminOverviewService service = createService();
        CourseClass c1 = course(UUID.randomUUID(), "SE104", "HK1", ClassStatus.ACTIVE);
        UUID a1 = UUID.randomUUID();
        UUID openSessionId = UUID.randomUUID();
        Instant deadline = Instant.parse("2026-11-30T12:00:00Z");

        var mc = memberCount(c1.getId(), 2L);
        var summary = assignmentSummary(a1, c1.getId(), deadline, Instant.parse("2026-11-20T00:00:00Z"));
        var enrolledStats = enrolledStats(2L, 1L);

        when(classes.findAllWithLecturer()).thenReturn(List.of(c1));
        when(members.countByClassIds(anyCollection())).thenReturn(List.of(mc));
        when(assignments.findSummariesByCourseClassIdIn(anyCollection())).thenReturn(List.of(summary));
        // Total actual file submissions = 3 (1 dropped student + 2 current), enrolled submissions = 2 (1 on-time, 1 late)
        when(submissions.countActualSubmissionsByClassIds(anyCollection(), eq("graded-by-lecturer"))).thenReturn(3L);
        when(submissions.countGradedActualSubmissionsByClassIds(anyCollection(), eq("graded-by-lecturer"))).thenReturn(2L);
        when(submissions.summarizeEnrolledActualSubmissionsByClassIds(anyCollection(), eq("graded-by-lecturer")))
                .thenReturn(enrolledStats);

        AttendanceSession openSession = AttendanceSession.builder()
                .id(openSessionId)
                .courseClass(c1)
                .status(SessionStatus.OPEN)
                .createdAt(Instant.parse("2026-11-30T08:00:00Z"))
                .build();
        when(sessions.findByCourseClassIdInOrderByCreatedAtDesc(anyCollection(), any(Pageable.class)))
                .thenReturn(List.of(openSession));
        // Only 2 of the 3 scanners remain in class_members -> presentCount capped to current member set
        when(records.countPresentMembersInSession(openSessionId)).thenReturn(2L);

        AdminOverviewResponse result = service.getOverview();

        assertThat(result.expectedSubmissionCount()).isEqualTo(2L);
        assertThat(result.enrolledSubmittedCount()).isEqualTo(2L);
        assertThat(result.onTimeSubmittedCount()).isEqualTo(1L);
        assertThat(result.lateSubmittedCount()).isEqualTo(1L);
        assertThat(result.submissionRate()).isEqualTo(100.0);
        assertThat(result.gradingRate()).isEqualTo(66.7);
        assertThat(result.ungradedSubmissionCount()).isEqualTo(1L);

        assertThat(result.recentSessions()).hasSize(1);
        assertThat(result.recentSessions().get(0).presentCount()).isEqualTo(2L);
        assertThat(result.recentSessions().get(0).expectedCount()).isEqualTo(2L);
        assertThat(result.recentSessions().get(0).attendanceRate()).isEqualTo(100.0);
    }

    @Test
    void lowAttendanceAlertUsesUnroundedThresholdAndExcludesArchivedClasses() {
        AdminOverviewService service = createService();
        CourseClass safeExact = course(UUID.randomUUID(), "IT001", "HK1", ClassStatus.ACTIVE);
        CourseClass borderWarning = course(UUID.randomUUID(), "SE104", "HK1", ClassStatus.ACTIVE);
        CourseClass archivedHigh = course(UUID.randomUUID(), "CS112", "HK1", ClassStatus.ARCHIVED);

        var tSafe = closedTotals(safeExact.getId(), 5L, 100L, 80L);          // absent 20/100 = 20.00% -> NO warning
        var tWarn = closedTotals(borderWarning.getId(), 10L, 10000L, 7999L); // absent 2001/10000 = 20.01% -> WARNING (rounded 20.0%)
        var tArch = closedTotals(archivedHigh.getId(), 3L, 10L, 5L);         // archived 50% -> excluded

        when(classes.findAllWithLecturer()).thenReturn(List.of(safeExact, borderWarning, archivedHigh));
        when(sessions.summarizeClosedAttendance(anyCollection())).thenReturn(List.of(tSafe, tWarn, tArch));

        AdminOverviewResponse result = service.getOverview();

        assertThat(result.lowAttendanceClassCount()).isEqualTo(1L);
        assertThat(result.lowAttendanceClasses()).hasSize(1);
        LowAttendanceClassSummary alert = result.lowAttendanceClasses().get(0);
        assertThat(alert.classCode()).isEqualTo("SE104");
        assertThat(alert.absenceRate()).isEqualTo(20.0);
        assertThat(alert.presentCount()).isEqualTo(7999L);
        assertThat(alert.expectedCount()).isEqualTo(10000L);
    }

    @Test
    void scheduleHeatmapUsesIso1To7DeduplicatesClassPerSlotAndShowsPastSemester() {
        AdminOverviewService service = createService();
        CourseClass activePast = course(UUID.randomUUID(), "NT531", "HK_OLD", ClassStatus.ACTIVE);
        ClassSchedule s1 = ClassSchedule.builder().id(UUID.randomUUID()).courseClass(activePast)
                .dayOfWeek(1).startTime(LocalTime.of(7, 30)).endTime(LocalTime.of(9, 0))
                .startDate(LocalDate.of(2026, 2, 1)).endDate(LocalDate.of(2026, 5, 31)).build();
        // Same class, same dayOfWeek=1, same slot=1 (09:00 < 09:30) -> must still count as 1 distinct class
        ClassSchedule s2 = ClassSchedule.builder().id(UUID.randomUUID()).courseClass(activePast)
                .dayOfWeek(1).startTime(LocalTime.of(9, 0)).endTime(LocalTime.of(10, 30))
                .startDate(LocalDate.of(2026, 2, 1)).endDate(LocalDate.of(2026, 5, 31)).build();
        ClassSchedule sSun = ClassSchedule.builder().id(UUID.randomUUID()).courseClass(activePast)
                .dayOfWeek(7).startTime(LocalTime.of(18, 0)).endTime(LocalTime.of(20, 0))
                .startDate(LocalDate.of(2026, 2, 1)).endDate(LocalDate.of(2026, 5, 31)).build();

        when(classes.findAllWithLecturer()).thenReturn(List.of(activePast));
        when(classes.findWithLecturerBySemester("HK_OLD")).thenReturn(List.of(activePast));
        UUID pastSemesterId = UUID.randomUUID();
        when(classes.findWithLecturerBySemesterId(pastSemesterId)).thenReturn(List.of(activePast));
        when(schedules.findByCourseClassIdIn(anyList())).thenReturn(List.of(s1, s2, sSun));

        AdminOverviewResponse unfiltered = service.getOverview();
        assertThat(unfiltered.scheduleHeatmap()).hasSize(35);
        assertThat(unfiltered.scheduleHeatmap()).allMatch(cell -> cell.classCount() == 0L);

        AdminOverviewResponse pastSemester = service.getOverview(" HK_OLD ");
        verify(classes).findWithLecturerBySemester("HK_OLD");
        assertThat(pastSemester.scheduleHeatmap()).hasSize(35);
        ScheduleHeatmapCell monSlot1 = pastSemester.scheduleHeatmap().stream()
                .filter(c -> c.dayOfWeek() == 1 && c.slot() == 1).findFirst().orElseThrow();
        ScheduleHeatmapCell sunSlot5 = pastSemester.scheduleHeatmap().stream()
                .filter(c -> c.dayOfWeek() == 7 && c.slot() == 5).findFirst().orElseThrow();
        assertThat(monSlot1.classCount()).isEqualTo(1L);
        assertThat(sunSlot5.classCount()).isEqualTo(1L);
        assertThat(service.getOverview(null, pastSemesterId).scheduleHeatmap()).isEqualTo(pastSemester.scheduleHeatmap());
    }

    @Test
    void attendanceTrendHas14DaysInHoChiMinhTimezone() {
        AdminOverviewService service = createService();
        CourseClass c1 = course(UUID.randomUUID(), "NT118", "HK1", ClassStatus.ACTIVE);
        when(classes.findAllWithLecturer()).thenReturn(List.of(c1));
        // 2026-11-29T18:00:00Z is 2026-11-30 01:00 in Asia/Ho_Chi_Minh!
        Instant vnTodayMorning = Instant.parse("2026-11-29T18:00:00Z");
        AttendanceSessionRepository.SessionAttendanceTotals sessionTotal =
                mock(AttendanceSessionRepository.SessionAttendanceTotals.class);
        when(sessionTotal.getCreatedAt()).thenReturn(vnTodayMorning);
        when(sessionTotal.getExpectedCount()).thenReturn(10L);
        when(sessionTotal.getPresentCount()).thenReturn(9L);
        when(sessions.summarizeClosedAttendanceBySession(anyCollection(), any())).thenReturn(List.of(sessionTotal));

        AdminOverviewResponse result = service.getOverview();

        assertThat(result.attendanceTrend()).hasSize(14);
        assertThat(result.weeklyNewUsers()).hasSize(6);
        assertThat(result.weeklyActivities()).hasSize(6);
        DailyAttendancePoint todayPoint = result.attendanceTrend().get(13);
        assertThat(todayPoint.date()).isEqualTo("2026-11-30");
        assertThat(todayPoint.sessionCount()).isEqualTo(1L);
        assertThat(todayPoint.attendanceRate()).isEqualTo(90.0);
        assertThat(result.attendanceTrend().get(0).date()).isEqualTo("2026-11-17");
        assertThat(result.attendanceTrend().get(0).attendanceRate()).isNull();
    }

    private CourseClass course(UUID id, String code, String semester, ClassStatus status) {
        return CourseClass.builder()
                .id(id)
                .code(code)
                .name("Môn " + code)
                .semester(semester)
                .status(status)
                .inviteCode(code)
                .lecturer(User.builder().id(UUID.randomUUID()).fullName("GV " + code).build())
                .build();
    }

    private AssignmentRepository.AssignmentSummary assignmentSummary(UUID id, UUID classId, Instant deadline, Instant createdAt) {
        AssignmentRepository.AssignmentSummary row = mock(AssignmentRepository.AssignmentSummary.class);
        when(row.getId()).thenReturn(id);
        when(row.getClassId()).thenReturn(classId);
        when(row.getDeadline()).thenReturn(deadline);
        when(row.getCreatedAt()).thenReturn(createdAt);
        return row;
    }

    private ClassMemberRepository.ClassMemberCount memberCount(UUID classId, long count) {
        ClassMemberRepository.ClassMemberCount row = mock(ClassMemberRepository.ClassMemberCount.class);
        when(row.getClassId()).thenReturn(classId);
        when(row.getMemberCount()).thenReturn(count);
        return row;
    }

    private SubmissionRepository.EnrolledSubmissionStats enrolledStats(long enrolledCount, long onTimeCount) {
        SubmissionRepository.EnrolledSubmissionStats row = mock(SubmissionRepository.EnrolledSubmissionStats.class);
        when(row.getEnrolledCount()).thenReturn(enrolledCount);
        when(row.getOnTimeCount()).thenReturn(onTimeCount);
        return row;
    }

    private AttendanceSessionRepository.ClosedAttendanceTotals closedTotals(
            UUID classId, long closedSessions, long expected, long present
    ) {
        AttendanceSessionRepository.ClosedAttendanceTotals row =
                mock(AttendanceSessionRepository.ClosedAttendanceTotals.class);
        when(row.getClassId()).thenReturn(classId);
        when(row.getClosedSessionCount()).thenReturn(closedSessions);
        when(row.getExpectedCount()).thenReturn(expected);
        when(row.getPresentCount()).thenReturn(present);
        return row;
    }
}
