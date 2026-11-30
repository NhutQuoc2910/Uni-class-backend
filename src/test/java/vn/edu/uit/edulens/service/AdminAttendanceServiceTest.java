package vn.edu.uit.edulens.service;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.domain.Specification;
import vn.edu.uit.edulens.dto.response.LiveAttendanceSessionResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminAttendanceSessionDetailResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminAttendanceSessionItem;
import vn.edu.uit.edulens.dto.response.admin.AdminAttendanceSummaryResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminSemesterPageResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminStudentAbsenceAlertItem;
import vn.edu.uit.edulens.dto.response.admin.LowAttendanceClassSummary;
import vn.edu.uit.edulens.entity.AttendanceRecord;
import vn.edu.uit.edulens.entity.AttendanceSession;
import vn.edu.uit.edulens.entity.ClassMember;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.AttendanceStatus;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.entity.enums.SessionStatus;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.AttendanceRecordRepository;
import vn.edu.uit.edulens.repository.AttendanceSessionRepository;
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import vn.edu.uit.edulens.repository.CourseClassRepository;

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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AdminAttendanceServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-30T10:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneId.of("Asia/Ho_Chi_Minh"));

    private CourseClassRepository classes;
    private AttendanceSessionRepository sessions;
    private AttendanceRecordRepository records;
    private ClassMemberRepository members;
    private AttendanceService attendanceService;

    private AdminAttendanceService createService() {
        classes = mock(CourseClassRepository.class);
        sessions = mock(AttendanceSessionRepository.class);
        records = mock(AttendanceRecordRepository.class);
        members = mock(ClassMemberRepository.class);
        attendanceService = mock(AttendanceService.class);

        when(classes.findAvailableSemesters()).thenReturn(List.of("HK1"));
        when(sessions.summarizeClosedAttendance(anyCollection())).thenReturn(List.of());
        when(sessions.summarizeClosedAttendanceBySessionIds(anyCollection())).thenReturn(List.of());
        when(records.countPresentMembersBySessionIds(anyCollection())).thenReturn(List.of());
        when(members.countByClassIds(anyCollection())).thenReturn(List.of());

        return new AdminAttendanceService(classes, sessions, records, members, attendanceService, FIXED_CLOCK);
    }

    @Test
    void summaryHandlesSemesterFilterZeroDenominatorsAndStaleCutoff() {
        AdminAttendanceService service = createService();
        CourseClass c1 = course(UUID.randomUUID(), "NT118", "HK1", ClassStatus.ACTIVE);
        when(classes.findWithLecturerBySemester("HK1")).thenReturn(List.of(c1));
        when(sessions.countByCourseClassIdInAndStatus(List.of(c1.getId()), SessionStatus.OPEN)).thenReturn(2L);
        when(sessions.countByCourseClassIdInAndStatusAndCreatedAtLessThanEqual(
                List.of(c1.getId()), SessionStatus.OPEN, NOW.minusSeconds(7200)))
                .thenReturn(1L);
        when(members.countHighAbsenceStudentsByActiveClassIds(List.of(c1.getId()))).thenReturn(3L);

        AdminAttendanceSummaryResponse summary = service.getSummary(" HK1 ");

        assertThat(summary.openSessionCount()).isEqualTo(2L);
        assertThat(summary.staleOpenSessionCount()).isEqualTo(1L);
        assertThat(summary.closedSessionCount()).isZero();
        assertThat(summary.overallAttendanceRate()).isNull();
        assertThat(summary.lowAttendanceClassCount()).isZero();
        assertThat(summary.highAbsenceStudentCount()).isEqualTo(3L);
        assertThat(summary.availableSemesters()).containsExactly("HK1");
    }

    @Test
    void listSessionsComputesStaleAt120MinutesAndCapsOpenSessionToCurrentMembers() {
        AdminAttendanceService service = createService();
        CourseClass c1 = course(UUID.randomUUID(), "NT118", "HK1", ClassStatus.ACTIVE);
        AttendanceSession staleOpen = AttendanceSession.builder()
                .id(UUID.randomUUID()).courseClass(c1).status(SessionStatus.OPEN)
                .createdAt(NOW.minusSeconds(7200)) // exactly 120m -> stale = true
                .build();
        AttendanceSession freshOpen = AttendanceSession.builder()
                .id(UUID.randomUUID()).courseClass(c1).status(SessionStatus.OPEN)
                .createdAt(NOW.minusSeconds(7140)) // 119m -> stale = false
                .build();

        when(sessions.findAll(any(Specification.class), eq(PageRequest.of(0, 20))))
                .thenReturn(new PageImpl<>(List.of(staleOpen, freshOpen), PageRequest.of(0, 20), 2));
        var memberCountRow = mock(ClassMemberRepository.ClassMemberCount.class);
        when(memberCountRow.getClassId()).thenReturn(c1.getId());
        when(memberCountRow.getMemberCount()).thenReturn(2L);
        when(members.countByClassIds(anyCollection())).thenReturn(List.of(memberCountRow));

        var p1 = mock(AttendanceRecordRepository.SessionPresentCount.class);
        when(p1.getSessionId()).thenReturn(staleOpen.getId());
        when(p1.getPresentCount()).thenReturn(2L);
        var p2 = mock(AttendanceRecordRepository.SessionPresentCount.class);
        when(p2.getSessionId()).thenReturn(freshOpen.getId());
        when(p2.getPresentCount()).thenReturn(1L);
        when(records.countPresentMembersBySessionIds(anyCollection())).thenReturn(List.of(p1, p2));

        AdminSemesterPageResponse<AdminAttendanceSessionItem> page =
                service.listSessions(null, null, null, null, 0, 20);

        assertThat(page.items()).hasSize(2);
        assertThat(page.items().get(0).stale()).isTrue();
        assertThat(page.items().get(0).presentCount()).isEqualTo(2L);
        assertThat(page.items().get(0).expectedCount()).isEqualTo(2L);
        assertThat(page.items().get(0).attendanceRate()).isEqualTo(100.0);
        assertThat(page.items().get(1).stale()).isFalse();
        assertThat(page.items().get(1).attendanceRate()).isEqualTo(50.0);
    }

    @Test
    void sessionDetailFiltersEligibleMembersOnClosedSessionComputesDistanceAndNormalizesStudentCode() {
        AdminAttendanceService service = createService();
        CourseClass c1 = course(UUID.randomUUID(), "SE104", "HK1", ClassStatus.ACTIVE);
        Instant openedAt = NOW.minusSeconds(3600);
        AttendanceSession closed = AttendanceSession.builder()
                .id(UUID.randomUUID()).courseClass(c1).status(SessionStatus.CLOSED)
                .createdAt(openedAt).closedAt(NOW)
                .wifiBssid("00:11:22:33:44:55").latitude(10.8700).longitude(106.8031).radiusMeters(50.0)
                .build();

        User stPresent = User.builder().id(UUID.randomUUID()).fullName("Nguyễn An")
                .email("an@uniclass.app").studentId(" 24520001 ").role(Role.ROLE_STUDENT).build();
        User stAbsent = User.builder().id(UUID.randomUUID()).fullName("Trần Bình")
                .email("binh@uniclass.app").studentId("   ").role(Role.ROLE_STUDENT).build();
        User stJoinedLate = User.builder().id(UUID.randomUUID()).fullName("Lê Chi")
                .email("chi@uniclass.app").studentId("24520099").role(Role.ROLE_STUDENT).build();

        List<ClassMember> allMembers = List.of(
                ClassMember.builder().id(UUID.randomUUID()).courseClass(c1).student(stPresent).joinedAt(openedAt.minusSeconds(60)).build(),
                ClassMember.builder().id(UUID.randomUUID()).courseClass(c1).student(stAbsent).joinedAt(openedAt).build(),
                ClassMember.builder().id(UUID.randomUUID()).courseClass(c1).student(stJoinedLate).joinedAt(openedAt.plusSeconds(10)).build()
        );
        AttendanceRecord rec = AttendanceRecord.builder()
                .id(UUID.randomUUID()).session(closed).student(stPresent)
                .status(AttendanceStatus.PRESENT).deviceId("DEV-1").verifiedBssid("00:11:22:33:44:55")
                .latitude(10.8700).longitude(106.8031).scannedAt(openedAt.plusSeconds(30))
                .build();

        when(sessions.findWithClassAndLecturerById(closed.getId())).thenReturn(Optional.of(closed));
        when(members.findWithStudentByCourseClassId(c1.getId())).thenReturn(allMembers);
        when(records.findWithStudentBySessionId(closed.getId())).thenReturn(List.of(rec));

        AdminAttendanceSessionDetailResponse detail = service.getSessionDetail(closed.getId());

        assertThat(detail.expectedCount()).isEqualTo(2L);
        assertThat(detail.presentCount()).isEqualTo(1L);
        assertThat(detail.absentCount()).isEqualTo(1L);
        assertThat(detail.attendanceRate()).isEqualTo(50.0);
        assertThat(detail.attendees()).hasSize(2);
        assertThat(detail.attendees().get(0).studentCode()).isEqualTo("24520001");
        assertThat(detail.attendees().get(0).status()).isEqualTo("PRESENT");
        assertThat(detail.attendees().get(0).distanceMeters()).isEqualTo(0.0);
        assertThat(detail.attendees().get(1).studentCode()).isNull();
        assertThat(detail.attendees().get(1).status()).isEqualTo("ABSENT");
        assertThat(detail.attendees().get(1).distanceMeters()).isNull();
    }

    @Test
    void closeSessionUsesLockEmitsOneStompAfterCommitAndIsIdempotent() {
        AdminAttendanceService service = createService();
        CourseClass c1 = course(UUID.randomUUID(), "NT118", "HK1", ClassStatus.ACTIVE);
        AttendanceSession open = AttendanceSession.builder()
                .id(UUID.randomUUID()).courseClass(c1).status(SessionStatus.OPEN)
                .createdAt(NOW.minusSeconds(9000))
                .build();
        LiveAttendanceSessionResponse livePayload = LiveAttendanceSessionResponse.builder()
                .sessionId(open.getId()).status("CLOSED").build();

        when(sessions.findForUpdateById(open.getId())).thenReturn(Optional.of(open));
        when(sessions.saveAndFlush(any(AttendanceSession.class))).thenAnswer(inv -> inv.getArgument(0));
        when(attendanceService.toLiveSessionResponse(any(AttendanceSession.class))).thenReturn(livePayload);
        var closedSummary = mock(AttendanceSessionRepository.SessionAttendanceTotals.class);
        when(closedSummary.getSessionId()).thenReturn(open.getId());
        when(closedSummary.getExpectedCount()).thenReturn(10L);
        when(closedSummary.getPresentCount()).thenReturn(8L);
        when(sessions.summarizeClosedAttendanceBySessionIds(List.of(open.getId()))).thenReturn(List.of(closedSummary));

        AdminAttendanceSessionItem closed = service.closeSession(open.getId());
        assertThat(closed.status()).isEqualTo(SessionStatus.CLOSED);
        assertThat(closed.closedAt()).isEqualTo(NOW);
        assertThat(closed.stale()).isFalse();
        assertThat(closed.presentCount()).isEqualTo(8L);
        assertThat(closed.expectedCount()).isEqualTo(10L);
        verify(attendanceService).broadcastLiveSessionAfterCommit(open.getId(), livePayload);

        // Second call when already CLOSED keeps closedAt and does NOT broadcast again
        Instant earlierClosed = NOW.minusSeconds(1200);
        open.setClosedAt(earlierClosed);
        AdminAttendanceSessionItem secondCall = service.closeSession(open.getId());
        assertThat(secondCall.closedAt()).isEqualTo(earlierClosed);
        verify(attendanceService).broadcastLiveSessionAfterCommit(any(), any());
        verify(sessions, never()).findById(any());

        assertThrows(AppException.class, () -> service.closeSession(UUID.randomUUID()));
    }

    @Test
    void lowAttendanceClassAndStudentAlertsEnforceStrictUnrounded20PercentBoundary() {
        AdminAttendanceService service = createService();
        CourseClass safeExact = course(UUID.randomUUID(), "IT001", "HK1", ClassStatus.ACTIVE);
        CourseClass borderWarning = course(UUID.randomUUID(), "SE104", "HK1", ClassStatus.ACTIVE);
        CourseClass archived = course(UUID.randomUUID(), "CS112", "HK1", ClassStatus.ARCHIVED);

        var tSafe = closedClassTotals(safeExact.getId(), 5L, 100L, 80L);           // 20.00% -> excluded
        var tWarn = closedClassTotals(borderWarning.getId(), 10L, 10000L, 7999L); // 20.01% -> warning
        var tArch = closedClassTotals(archived.getId(), 3L, 10L, 0L);             // archived -> excluded

        when(classes.findAllWithLecturer()).thenReturn(List.of(safeExact, borderWarning, archived));
        when(sessions.summarizeClosedAttendance(anyCollection())).thenReturn(List.of(tSafe, tWarn, tArch));

        AdminSemesterPageResponse<LowAttendanceClassSummary> classAlerts = service.listLowAttendanceClasses(null, 0, 20);
        assertThat(classAlerts.items()).hasSize(1);
        assertThat(classAlerts.items().get(0).classCode()).isEqualTo("SE104");
        assertThat(classAlerts.items().get(0).absenceRate()).isEqualTo(20.0);

        var proj = mock(ClassMemberRepository.HighAbsenceStudentProjection.class);
        when(proj.getStudentId()).thenReturn(UUID.randomUUID());
        when(proj.getFullName()).thenReturn("Trần Bình");
        when(proj.getEmail()).thenReturn("binh@uniclass.app");
        when(proj.getStudentCode()).thenReturn(" 24520002 ");
        when(proj.getClassId()).thenReturn(borderWarning.getId());
        when(proj.getClassCode()).thenReturn("SE104");
        when(proj.getClassName()).thenReturn("Môn SE104");
        when(proj.getSemester()).thenReturn("HK1");
        when(proj.getPresentCount()).thenReturn(7999L);
        when(proj.getEligibleSessionCount()).thenReturn(10000L);

        when(members.findHighAbsenceStudents(List.of(safeExact.getId(), borderWarning.getId()), "%binh%", PageRequest.of(0, 20)))
                .thenReturn(new PageImpl<>(List.of(proj), PageRequest.of(0, 20), 1));

        AdminSemesterPageResponse<AdminStudentAbsenceAlertItem> studentAlerts =
                service.listHighAbsenceStudents(" Binh ", null, null, 0, 20);
        assertThat(studentAlerts.items()).hasSize(1);
        assertThat(studentAlerts.items().get(0).studentCode()).isEqualTo("24520002");
        assertThat(studentAlerts.items().get(0).absentCount()).isEqualTo(2001L);
        assertThat(studentAlerts.items().get(0).absenceRate()).isEqualTo(20.0);

        // Archived class filtered out -> empty result without touching members repository
        AdminSemesterPageResponse<AdminStudentAbsenceAlertItem> emptyArchived =
                service.listHighAbsenceStudents(null, null, archived.getId(), 0, 20);
        assertThat(emptyArchived.items()).isEmpty();
        verifyNoInteractions(attendanceService);
    }

    private CourseClass course(UUID id, String code, String semester, ClassStatus status) {
        return CourseClass.builder()
                .id(id).code(code).name("Môn " + code).semester(semester).status(status)
                .inviteCode(code)
                .lecturer(User.builder().id(UUID.randomUUID()).fullName("GV " + code).build())
                .build();
    }

    private AttendanceSessionRepository.ClosedAttendanceTotals closedClassTotals(
            UUID classId, long closedSessions, long expected, long present
    ) {
        var row = mock(AttendanceSessionRepository.ClosedAttendanceTotals.class);
        when(row.getClassId()).thenReturn(classId);
        when(row.getClosedSessionCount()).thenReturn(closedSessions);
        when(row.getExpectedCount()).thenReturn(expected);
        when(row.getPresentCount()).thenReturn(present);
        return row;
    }
}
