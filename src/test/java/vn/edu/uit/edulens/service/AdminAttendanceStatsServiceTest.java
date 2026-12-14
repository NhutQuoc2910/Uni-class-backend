package vn.edu.uit.edulens.service;

import org.junit.jupiter.api.Test;
import vn.edu.uit.edulens.dto.response.admin.AdminAttendanceResponse;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.repository.AttendanceSessionRepository;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AdminAttendanceStatsServiceTest {
    @Test
    void roundsSharedStatisticsAndSuppliesEmptyStats() {
        CourseClass withSessions = CourseClass.builder().id(UUID.randomUUID()).code("C01").name("Lớp 1").build();
        CourseClass withoutSessions = CourseClass.builder().id(UUID.randomUUID()).code("C02").name("Lớp 2").build();
        AttendanceSessionRepository sessions = mock(AttendanceSessionRepository.class);
        AttendanceSessionRepository.ClosedAttendanceTotals totals =
                mock(AttendanceSessionRepository.ClosedAttendanceTotals.class);
        when(totals.getClassId()).thenReturn(withSessions.getId());
        when(totals.getClosedSessionCount()).thenReturn(2L);
        when(totals.getPresentCount()).thenReturn(2L);
        when(totals.getExpectedCount()).thenReturn(3L);
        when(sessions.summarizeClosedAttendance(List.of(withSessions.getId(), withoutSessions.getId())))
                .thenReturn(List.of(totals));

        Map<UUID, AdminAttendanceResponse> summary =
                new AdminAttendanceStatsService(sessions, AttendanceSummaryFixtures.emptyService(), java.time.Clock.systemUTC()).summarize(List.of(withSessions, withoutSessions));

        assertThat(summary.get(withSessions.getId()).attendanceRate()).isEqualTo(66.7);
        assertThat(summary.get(withoutSessions.getId()).attendanceRate()).isNull();
        assertThat(summary.get(withoutSessions.getId()).closedSessionCount()).isZero();
    }
}
