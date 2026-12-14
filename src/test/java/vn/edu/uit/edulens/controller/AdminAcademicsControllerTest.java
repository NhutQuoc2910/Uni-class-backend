package vn.edu.uit.edulens.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import vn.edu.uit.edulens.config.SecurityConfig;
import vn.edu.uit.edulens.dto.response.admin.AdminAcademicsSummaryResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminAssignmentDetailResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminAssignmentStatus;
import vn.edu.uit.edulens.dto.response.admin.AdminSemesterPageResponse;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.security.CustomUserDetailsService;
import vn.edu.uit.edulens.security.JwtAuthenticationFilter;
import vn.edu.uit.edulens.security.JwtTokenProvider;
import vn.edu.uit.edulens.service.AdminAcademicsService;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = AdminAcademicsController.class)
@Import({SecurityConfig.class, JwtAuthenticationFilter.class})
class AdminAcademicsControllerTest {

    @Autowired private MockMvc mvc;
    @MockBean private AdminAcademicsService academicsService;
    @MockBean private vn.edu.uit.edulens.service.AdminAcademicDeletionService deletion;
    @MockBean private CustomUserDetailsService users;
    @MockBean private JwtTokenProvider tokens;

    @Test
    void enforcesAdminRbacAndReturnsSummaryAssignmentsAndMaterials() throws Exception {
        mvc.perform(get("/api/v1/admin/academics/summary"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/admin/academics/summary").with(user("lecturer").roles("LECTURER")))
                .andExpect(status().isForbidden());

        UUID classId = UUID.randomUUID();
        when(academicsService.getSummary("HK1", null, classId)).thenReturn(new AdminAcademicsSummaryResponse(
                4, 2, 2, 10, 6, 5, 1, 60.0, 6, 4, 2, 1, 66.7, 7, 5, 2, 1
        ));

        mvc.perform(get("/api/v1/admin/academics/summary").with(user("admin").roles("ADMIN"))
                        .param("semester", "HK1")
                        .param("classId", classId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.assignmentCount").value(4))
                .andExpect(jsonPath("$.data.urgentAnnouncementCount").value(1));

        when(academicsService.listAssignments("lab", "HK1", null, classId, AdminAssignmentStatus.OPEN, true, 0, 20))
                .thenReturn(new AdminSemesterPageResponse<>(List.of(), 0, 20, 0, List.of("HK1")));
        mvc.perform(get("/api/v1/admin/academics/assignments").with(user("admin").roles("ADMIN"))
                        .param("q", "lab")
                        .param("semester", "HK1")
                        .param("classId", classId.toString())
                        .param("status", "OPEN")
                        .param("hasUngraded", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.availableSemesters[0]").value("HK1"));
    }

    @Test
    void handlesInvalidEnumUuidAndAssignmentNotFound() throws Exception {
        UUID missingId = UUID.randomUUID();
        when(academicsService.getAssignmentDetail(missingId)).thenThrow(new AppException(ErrorCode.ASSIGNMENT_NOT_FOUND));

        mvc.perform(get("/api/v1/admin/academics/assignments").with(user("admin").roles("ADMIN"))
                        .param("status", "WRONG"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(ErrorCode.INVALID_INPUT.getCode()));

        mvc.perform(get("/api/v1/admin/academics/materials").with(user("admin").roles("ADMIN"))
                        .param("classId", "not-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(ErrorCode.INVALID_INPUT.getCode()));

        mvc.perform(get("/api/v1/admin/academics/assignments/{id}", missingId).with(user("admin").roles("ADMIN")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(ErrorCode.ASSIGNMENT_NOT_FOUND.getCode()));
    }

    @Test
    void missingMaterialReturns404() throws Exception {
        UUID missing = UUID.randomUUID();
        when(academicsService.getMaterialDetail(missing)).thenThrow(new AppException(ErrorCode.FILE_NOT_FOUND));
        mvc.perform(get("/api/v1/admin/academics/materials/{id}", missing).with(user("admin").roles("ADMIN")))
                .andExpect(status().isNotFound());
    }

    @Test
    void returnsAssignmentDetailWithNullSubmissionRateWhenEmptyClass() throws Exception {
        UUID assignmentId = UUID.randomUUID();
        when(academicsService.getAssignmentDetail(assignmentId)).thenReturn(new AdminAssignmentDetailResponse(
                assignmentId, UUID.randomUUID(), "IT001", "Lập trình", "HK1", "GV A",
                "Bài 1", "Chi tiết", Instant.parse("2026-12-01T00:00:00Z"),
                Instant.parse("2026-11-20T00:00:00Z"), AdminAssignmentStatus.OPEN,
                false, null, false, 0, 0, 0, 0, null, 0, 0, 0, 0, null, null, List.of()
        ));

        mvc.perform(get("/api/v1/admin/academics/assignments/{id}", assignmentId).with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value("Bài 1"))
                .andExpect(jsonPath("$.data.submissionRate").doesNotExist());
    }
}
