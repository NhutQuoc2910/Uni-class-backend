package vn.edu.uit.edulens.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import vn.edu.uit.edulens.config.SecurityConfig;
import vn.edu.uit.edulens.dto.response.admin.AdminAttendanceSessionDetailResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminAttendanceSessionItem;
import vn.edu.uit.edulens.dto.response.admin.AdminAttendanceSummaryResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminSemesterPageResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminSessionAttendeeItem;
import vn.edu.uit.edulens.dto.response.admin.AdminStudentAbsenceAlertItem;
import vn.edu.uit.edulens.dto.response.admin.LowAttendanceClassSummary;
import vn.edu.uit.edulens.entity.enums.SessionStatus;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.security.CustomUserDetailsService;
import vn.edu.uit.edulens.security.JwtAuthenticationFilter;
import vn.edu.uit.edulens.security.JwtTokenProvider;
import vn.edu.uit.edulens.service.AdminAttendanceService;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = AdminAttendanceSessionController.class)
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, AdminRequestExceptionHandler.class})
class AdminAttendanceSessionControllerTest {

    @Autowired
    private MockMvc mvc;

    @MockBean
    private AdminAttendanceService attendanceService;

    @MockBean
    private CustomUserDetailsService users;

    @MockBean
    private JwtTokenProvider tokens;

    @Test
    void rejectsUnauthenticatedAndNonAdminUsers() throws Exception {
        UUID sessionId = UUID.randomUUID();
        mvc.perform(get("/api/v1/admin/attendance/summary"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/admin/attendance/summary").with(user("student").roles("STUDENT")))
                .andExpect(status().isForbidden());
        mvc.perform(put("/api/v1/admin/attendance/sessions/{id}/close", sessionId).with(user("lecturer").roles("LECTURER")))
                .andExpect(status().isForbidden());
    }

    @Test
    void validatesParamsAndMapsSessionNotFound() throws Exception {
        UUID missingId = UUID.randomUUID();
        when(attendanceService.getSessionDetail(missingId)).thenThrow(new AppException(ErrorCode.SESSION_NOT_FOUND));

        mvc.perform(get("/api/v1/admin/attendance/sessions").with(user("admin").roles("ADMIN"))
                        .param("status", "INVALID_STATUS"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(ErrorCode.INVALID_INPUT.getCode()));

        mvc.perform(get("/api/v1/admin/attendance/sessions").with(user("admin").roles("ADMIN"))
                        .param("classId", "not-a-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(ErrorCode.INVALID_INPUT.getCode()));

        mvc.perform(get("/api/v1/admin/attendance/sessions/{id}", missingId).with(user("admin").roles("ADMIN")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(ErrorCode.SESSION_NOT_FOUND.getCode()));
    }

    @Test
    void servesSummarySessionsDetailCloseAndBothAlertLevels() throws Exception {
        UUID classId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        UUID studentId = UUID.randomUUID();
        Instant openedAt = Instant.parse("2026-11-30T08:00:00Z");

        when(attendanceService.getSummary("HK1")).thenReturn(new AdminAttendanceSummaryResponse(
                1L, 1L, 0L, 0L, 0L, null, 1L, 2L, List.of("HK1")));

        AdminAttendanceSessionItem openItem = new AdminAttendanceSessionItem(
                sessionId, classId, "NT118", "Phát triển ứng dụng", "HK1", "TS. An",
                SessionStatus.OPEN, openedAt, null, 0L, 0L, null, true);
        when(attendanceService.listSessions("nt", "HK1", classId, SessionStatus.OPEN, 0, 20))
                .thenReturn(new AdminSemesterPageResponse<>(List.of(openItem), 0, 20, 1L, List.of("HK1")));

        AdminAttendanceSessionDetailResponse detail = new AdminAttendanceSessionDetailResponse(
                sessionId, classId, "NT118", "Phát triển ứng dụng", "HK1", "B3.04", "TS. An",
                SessionStatus.OPEN, openedAt, null, 0L, 1L, 1L, 0.0, true,
                "00:11:22:33:44:55", 10.87, 106.8031, 50.0,
                List.of(new AdminSessionAttendeeItem(
                        studentId, "Nguyễn An", "an@uniclass.app", null,
                        openedAt.minusSeconds(60), "ABSENT", null, null, null, null, null)));
        when(attendanceService.getSessionDetail(sessionId)).thenReturn(detail);

        AdminAttendanceSessionItem closedItem = new AdminAttendanceSessionItem(
                sessionId, classId, "NT118", "Phát triển ứng dụng", "HK1", "TS. An",
                SessionStatus.CLOSED, openedAt, openedAt.plusSeconds(3600), 1L, 1L, 100.0, false);
        when(attendanceService.closeSession(sessionId)).thenReturn(closedItem);

        when(attendanceService.listLowAttendanceClasses("HK1", 0, 20)).thenReturn(
                new AdminSemesterPageResponse<>(List.of(new LowAttendanceClassSummary(
                        classId, "NT118", "Phát triển ứng dụng", "TS. An", 5L, 7999L, 10000L, 80.0, 20.0)),
                        0, 20, 1L, List.of("HK1")));
        when(attendanceService.listHighAbsenceStudents("an", "HK1", classId, 0, 20)).thenReturn(
                new AdminSemesterPageResponse<>(List.of(new AdminStudentAbsenceAlertItem(
                        studentId, "Nguyễn An", "an@uniclass.app", "24520001",
                        classId, "NT118", "Phát triển ứng dụng", "HK1", 2L, 5L, 3L, 60.0)),
                        0, 20, 1L, List.of("HK1")));

        mvc.perform(get("/api/v1/admin/attendance/summary").param("semester", "HK1").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.staleOpenSessionCount").value(1))
                .andExpect(jsonPath("$.data.overallAttendanceRate").isEmpty());

        mvc.perform(get("/api/v1/admin/attendance/sessions").with(user("admin").roles("ADMIN"))
                        .param("q", "nt").param("semester", "HK1")
                        .param("classId", classId.toString()).param("status", "OPEN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].closedAt").isEmpty())
                .andExpect(jsonPath("$.data.items[0].stale").value(true));

        mvc.perform(get("/api/v1/admin/attendance/sessions/{id}", sessionId).with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.wifiBssid").value("00:11:22:33:44:55"))
                .andExpect(jsonPath("$.data.attendees[0].studentCode").isEmpty());

        mvc.perform(put("/api/v1/admin/attendance/sessions/{id}/close", sessionId).with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CLOSED"))
                .andExpect(jsonPath("$.data.stale").value(false));

        mvc.perform(get("/api/v1/admin/attendance/alerts/classes").param("semester", "HK1").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].absenceRate").value(20.0));

        mvc.perform(get("/api/v1/admin/attendance/alerts/students").with(user("admin").roles("ADMIN"))
                        .param("q", "an").param("semester", "HK1").param("classId", classId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].studentCode").value("24520001"))
                .andExpect(jsonPath("$.data.items[0].absentCount").value(3));
    }
}
