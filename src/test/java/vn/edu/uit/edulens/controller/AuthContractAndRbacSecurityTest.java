package vn.edu.uit.edulens.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import vn.edu.uit.edulens.config.SecurityConfig;
import vn.edu.uit.edulens.dto.request.CreateAssignmentRequest;
import vn.edu.uit.edulens.dto.request.CreateMaterialRequest;
import vn.edu.uit.edulens.dto.request.GradeSubmissionRequest;
import vn.edu.uit.edulens.dto.request.OpenAttendanceSessionRequest;
import vn.edu.uit.edulens.dto.request.ResetPasswordRequest;
import vn.edu.uit.edulens.dto.request.VerifyOtpRequest;
import vn.edu.uit.edulens.dto.response.AssignmentSubmissionListResponse;
import vn.edu.uit.edulens.dto.response.ClassDetailResponse;
import vn.edu.uit.edulens.dto.response.ClassMemberItemResponse;
import vn.edu.uit.edulens.dto.response.ClassStatisticsResponse;
import vn.edu.uit.edulens.dto.response.LiveAttendanceSessionResponse;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.entity.enums.UserStatus;
import vn.edu.uit.edulens.security.CustomUserDetails;
import vn.edu.uit.edulens.security.CustomUserDetailsService;
import vn.edu.uit.edulens.security.JwtAuthenticationFilter;
import vn.edu.uit.edulens.security.JwtTokenProvider;
import vn.edu.uit.edulens.service.AssignmentService;
import vn.edu.uit.edulens.service.AttendanceService;
import vn.edu.uit.edulens.service.ClassEnrollmentService;
import vn.edu.uit.edulens.service.ClassService;
import vn.edu.uit.edulens.service.LecturerClassMemberService;
import vn.edu.uit.edulens.service.ScheduleService;

import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {ClassController.class, AssignmentController.class, AttendanceController.class})
@Import({SecurityConfig.class, JwtAuthenticationFilter.class})
@ActiveProfiles("test")
public class AuthContractAndRbacSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean private ClassEnrollmentService enrollment;
    @MockBean private vn.edu.uit.edulens.service.ClassWriteRequestService classWrites;
    @MockBean private LecturerClassMemberService lecturerMembers;

    @MockBean
    private JwtTokenProvider tokenProvider;

    @MockBean
    private CustomUserDetailsService userDetailsService;

    @MockBean
    private ClassService classService;

    @MockBean
    private AssignmentService assignmentService;

    @MockBean
    private AttendanceService attendanceService;

    @MockBean
    private ScheduleService scheduleService;

    private CustomUserDetails studentDetails;
    private CustomUserDetails lecturerDetails;

    private final UUID classId = UUID.randomUUID();
    private final UUID studentId = UUID.randomUUID();
    private final UUID assignmentId = UUID.randomUUID();
    private final UUID sessionId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        User student = User.builder()
                .id(studentId)
                .email("student@uit.edu.vn")
                .passwordHash("hashed")
                .fullName("Nguyen Van Sinh Vien")
                .role(Role.ROLE_STUDENT)
                .status(UserStatus.ACTIVE)
                .build();
        studentDetails = new CustomUserDetails(student);

        User lecturer = User.builder()
                .id(UUID.randomUUID())
                .email("lecturer@uit.edu.vn")
                .passwordHash("hashed")
                .fullName("Tran Van Giang Vien")
                .role(Role.ROLE_LECTURER)
                .status(UserStatus.ACTIVE)
                .build();
        lecturerDetails = new CustomUserDetails(lecturer);
    }

    @Test
    void missingOrMalformedOpenBodyIsInvalidInput() throws Exception {
        for (String body : new String[]{"", "{"}) {
            mockMvc.perform(post("/api/v1/classes/{classId}/attendance-sessions", classId)
                            .with(user(lecturerDetails)).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value(40000));
        }
    }

    @Test
    void adminsCannotWriteAttendanceThroughMobileEndpoints() throws Exception {
        var admin = user("admin").roles("ADMIN");
        UUID classId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        UUID studentId = UUID.randomUUID();

        mockMvc.perform(post("/api/v1/classes/{classId}/attendance-sessions", classId).with(admin)
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"occurrenceKey":"lesson","location":{"latitude":10.8,"longitude":106.8,"accuracyMeters":5}}
                                """))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(40300));
        mockMvc.perform(post("/api/v1/attendance/check-in").with(admin)
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"sessionId":"%s","deviceId":"fixture","location":{"latitude":10.8,"longitude":106.8,"accuracyMeters":5}}
                                """.formatted(sessionId)))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(40300));
        mockMvc.perform(put("/api/v1/attendance-sessions/{sessionId}/students/{studentId}", sessionId, studentId)
                        .with(admin).contentType(MediaType.APPLICATION_JSON).content("""
                                {"status":"PRESENT"}
                                """))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(40300));
        mockMvc.perform(put("/api/v1/attendance-sessions/{sessionId}/close", sessionId).with(admin))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(40300));
        org.mockito.Mockito.verifyNoInteractions(attendanceService);
    }

    @Nested
    @DisplayName("1. OTP DTO Contract JSON Alias Deserialization Tests")
    class OtpDtoContractTests {

        @Test
        @DisplayName("VerifyOtpRequest deserializes with 'otp' alias")
        void testVerifyOtpRequestWithOtpAlias() throws Exception {
            String json = "{\"email\": \"student@uit.edu.vn\", \"otp\": \"123456\"}";
            VerifyOtpRequest request = objectMapper.readValue(json, VerifyOtpRequest.class);

            assertThat(request.getEmail()).isEqualTo("student@uit.edu.vn");
            assertThat(request.getOtpCode()).isEqualTo("123456");
        }

        @Test
        @DisplayName("VerifyOtpRequest deserializes with standard 'otpCode'")
        void testVerifyOtpRequestWithOtpCodeField() throws Exception {
            String json = "{\"email\": \"student@uit.edu.vn\", \"otpCode\": \"654321\"}";
            VerifyOtpRequest request = objectMapper.readValue(json, VerifyOtpRequest.class);

            assertThat(request.getEmail()).isEqualTo("student@uit.edu.vn");
            assertThat(request.getOtpCode()).isEqualTo("654321");
        }

        @Test
        @DisplayName("ResetPasswordRequest deserializes with 'otp' alias")
        void testResetPasswordRequestWithOtpAlias() throws Exception {
            String json = "{\"email\": \"student@uit.edu.vn\", \"otp\": \"123456\", \"newPassword\": \"newSecretPassword\"}";
            ResetPasswordRequest request = objectMapper.readValue(json, ResetPasswordRequest.class);

            assertThat(request.getEmail()).isEqualTo("student@uit.edu.vn");
            assertThat(request.getOtpCode()).isEqualTo("123456");
            assertThat(request.getNewPassword()).isEqualTo("newSecretPassword");
        }

        @Test
        @DisplayName("ResetPasswordRequest deserializes with standard 'otpCode'")
        void testResetPasswordRequestWithOtpCodeField() throws Exception {
            String json = "{\"email\": \"student@uit.edu.vn\", \"otpCode\": \"654321\", \"newPassword\": \"newSecretPassword\"}";
            ResetPasswordRequest request = objectMapper.readValue(json, ResetPasswordRequest.class);

            assertThat(request.getEmail()).isEqualTo("student@uit.edu.vn");
            assertThat(request.getOtpCode()).isEqualTo("654321");
            assertThat(request.getNewPassword()).isEqualTo("newSecretPassword");
        }
    }

    @Nested
    @DisplayName("2. Method-Level RBAC Security Tests (ClassController)")
    class ClassControllerRbacTests {

        @Test
        void legacyClassCreationRejectsAllAuthenticatedRolesBeforeReadingBody() throws Exception {
            for (var principal : java.util.List.of(studentDetails, lecturerDetails)) {
                mockMvc.perform(post("/api/v1/classes")
                                .with(user(principal)).contentType(MediaType.APPLICATION_JSON).content("{"))
                        .andExpect(status().isForbidden())
                        .andExpect(jsonPath("$.code").value(40300));
            }
            mockMvc.perform(post("/api/v1/classes")
                            .with(user("admin").roles("ADMIN")).contentType(MediaType.APPLICATION_JSON).content("{"))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(40300));
            mockMvc.perform(post("/api/v1/classes")).andExpect(status().isUnauthorized());
        }

        @Test
        void retiredClassArchiveIsForbiddenForAllAuthenticatedRoles() throws Exception {
            String url = "/api/v1/classes/{classId}/archive";
            for (var account : List.of(user(studentDetails), user(lecturerDetails), user("admin").roles("ADMIN"))) {
                mockMvc.perform(put(url, "invalid-id").with(account))
                        .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(40300));
            }
            mockMvc.perform(put(url, classId)).andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("GET /api/v1/classes/{classId}/members - Student 403 Forbidden, Lecturer 200 OK")
        void testGetClassMembersRbac() throws Exception {
            when(classService.getClassMembers(eq(classId), eq(lecturerDetails.getId()))).thenReturn(Collections.emptyList());

            // Student -> 403
            mockMvc.perform(get("/api/v1/classes/{classId}/members", classId)
                            .with(user(studentDetails)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value(40300));

            // Lecturer -> 200
            mockMvc.perform(get("/api/v1/classes/{classId}/members", classId)
                            .with(user(lecturerDetails)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true));
        }

        @Test
        void retiredClassMemberDeleteIsForbiddenForAllAuthenticatedRoles() throws Exception {
            String url = "/api/v1/classes/{classId}/members/{studentId}";
            for (var account : List.of(user(studentDetails), user(lecturerDetails), user("admin").roles("ADMIN"))) {
                mockMvc.perform(delete(url, "invalid-class", "invalid-student").with(account))
                        .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(40300));
            }
            mockMvc.perform(delete(url, classId, studentId)).andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("POST /api/v1/classes/{classId}/materials - Student 403 Forbidden, Lecturer 200 OK")
        void testCreateMaterialRbac() throws Exception {
            CreateMaterialRequest req = CreateMaterialRequest.builder()
                    .title("Slide Bài Giảng Chương 1")
                    .fileUrl("https://storage.uit.edu.vn/materials/slide1.pdf")
                    .fileType("pdf")
                    .build();

            when(classService.createMaterial(eq(classId), eq(lecturerDetails.getId()), any()))
                    .thenReturn(new ClassDetailResponse.MaterialItem(UUID.randomUUID(), req.getTitle(), req.getFileUrl(), req.getFileType(), "2026-10-31"));

            // Student -> 403
            mockMvc.perform(post("/api/v1/classes/{classId}/materials", classId)
                            .with(user(studentDetails))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value(40300));

            // Lecturer -> 200
            mockMvc.perform(post("/api/v1/classes/{classId}/materials", classId)
                            .with(user(lecturerDetails))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true));
        }

        @Test
        @DisplayName("POST /api/v1/classes/{classId}/assignments - Student 403 Forbidden, Lecturer 200 OK")
        void testCreateAssignmentRbac() throws Exception {
            CreateAssignmentRequest req = CreateAssignmentRequest.builder()
                    .title("Bài tập tuần 1")
                    .deadline("2026-11-15T23:59:59")
                    .build();

            when(assignmentService.createAssignment(eq(classId), eq(lecturerDetails.getId()), any()))
                    .thenReturn(new ClassDetailResponse.ClassAssignmentItem(assignmentId, req.getTitle(), "desc", req.getDeadline(), null, false, null, null));

            // Student -> 403
            mockMvc.perform(post("/api/v1/classes/{classId}/assignments", classId)
                            .with(user(studentDetails))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value(40300));

            // Lecturer -> 200
            mockMvc.perform(post("/api/v1/classes/{classId}/assignments", classId)
                            .with(user(lecturerDetails))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true));
        }

        @Test
        @DisplayName("POST /api/v1/classes/{classId}/attendance-sessions - Student 403 Forbidden, Lecturer 200 OK")
        void testOpenAttendanceSessionRbac() throws Exception {
            OpenAttendanceSessionRequest req = OpenAttendanceSessionRequest.builder()
                    .occurrenceKey("test-occurrence")
                    .build();

            when(attendanceService.openSession(eq(classId), any(), eq(lecturerDetails.getId())))
                    .thenReturn(LiveAttendanceSessionResponse.builder().sessionId(sessionId).status("OPEN").build());

            // Student -> 403
            mockMvc.perform(post("/api/v1/classes/{classId}/attendance-sessions", classId)
                            .with(user(studentDetails))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value(40300));

            // Lecturer -> 200
            mockMvc.perform(post("/api/v1/classes/{classId}/attendance-sessions", classId)
                            .with(user(lecturerDetails))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true));
        }

        @Test
        @DisplayName("GET /api/v1/classes/{classId}/statistics - Student 403 Forbidden, Lecturer 200 OK")
        void testGetClassStatisticsRbac() throws Exception {
            when(classService.getClassStatistics(eq(classId), eq(lecturerDetails.getId())))
                    .thenReturn(ClassStatisticsResponse.builder().classId(classId).enrolledCount(45).build());

            // Student -> 403
            mockMvc.perform(get("/api/v1/classes/{classId}/statistics", classId)
                            .with(user(studentDetails)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value(40300));

            // Lecturer -> 200
            mockMvc.perform(get("/api/v1/classes/{classId}/statistics", classId)
                            .with(user(lecturerDetails)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true));
        }

        @Test
        @DisplayName("DELETE /api/v1/classes/{classId}/materials/{materialId} - Student 403 Forbidden, Lecturer 200 OK")
        void testDeleteMaterialRbac() throws Exception {
            UUID materialId = UUID.randomUUID();

            // Student -> 403
            mockMvc.perform(delete("/api/v1/classes/{classId}/materials/{materialId}", classId, materialId)
                            .with(user(studentDetails)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value(40300));

            // Lecturer -> 200
            mockMvc.perform(delete("/api/v1/classes/{classId}/materials/{materialId}", classId, materialId)
                            .with(user(lecturerDetails)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true));
        }

        @Test
        @DisplayName("DELETE /api/v1/classes/{classId}/assignments/{assignmentId} - Student 403 Forbidden, Lecturer 200 OK")
        void testDeleteAssignmentRbac() throws Exception {
            UUID assignmentId = UUID.randomUUID();

            // Student -> 403
            mockMvc.perform(delete("/api/v1/classes/{classId}/assignments/{assignmentId}", classId, assignmentId)
                            .with(user(studentDetails)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value(40300));

            // Lecturer -> 200
            mockMvc.perform(delete("/api/v1/classes/{classId}/assignments/{assignmentId}", classId, assignmentId)
                            .with(user(lecturerDetails)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true));
        }

        @Test
        @DisplayName("DELETE /api/v1/classes/{classId}/schedules/{scheduleId} - Student 403 Forbidden, Lecturer 200 OK")
        void testDeleteScheduleRbac() throws Exception {
            UUID scheduleId = UUID.randomUUID();

            // Student -> 403
            mockMvc.perform(delete("/api/v1/classes/{classId}/schedules/{scheduleId}", classId, scheduleId)
                            .with(user(studentDetails)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value(40300));

            // Lecturer -> 200
            mockMvc.perform(delete("/api/v1/classes/{classId}/schedules/{scheduleId}", classId, scheduleId)
                            .with(user(lecturerDetails)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true));
        }

        @Test
        void retiredClassDeleteIsForbiddenForAllAuthenticatedRoles() throws Exception {
            String url = "/api/v1/classes/{classId}";
            for (var account : List.of(user(studentDetails), user(lecturerDetails), user("admin").roles("ADMIN"))) {
                mockMvc.perform(delete(url, "invalid-id").with(account))
                        .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(40300));
            }
            mockMvc.perform(delete(url, classId)).andExpect(status().isUnauthorized());
        }
    }

    @Nested
    @DisplayName("3. Method-Level RBAC Security Tests (AssignmentController)")
    class AssignmentControllerRbacTests {

        @Test
        @DisplayName("GET /api/v1/assignments/{assignmentId}/submissions - Student 403 Forbidden, Lecturer 200 OK")
        void testGetAssignmentSubmissionsRbac() throws Exception {
            when(assignmentService.getAssignmentSubmissions(eq(assignmentId), eq(lecturerDetails.getId())))
                    .thenReturn(AssignmentSubmissionListResponse.builder().assignmentId(assignmentId).submissions(Collections.emptyList()).build());

            // Student -> 403
            mockMvc.perform(get("/api/v1/assignments/{assignmentId}/submissions", assignmentId)
                            .with(user(studentDetails)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value(40300));

            // Lecturer -> 200
            mockMvc.perform(get("/api/v1/assignments/{assignmentId}/submissions", assignmentId)
                            .with(user(lecturerDetails)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true));
        }

        @Test
        @DisplayName("PUT /api/v1/assignments/{assignmentId}/submissions/{studentId}/grade - Student 403 Forbidden, Lecturer 200 OK")
        void testGradeSubmissionRbac() throws Exception {
            GradeSubmissionRequest req = GradeSubmissionRequest.builder()
                    .score(9.5)
                    .feedback("Làm bài tốt")
                    .build();

            when(assignmentService.gradeSubmission(eq(assignmentId), eq(studentId), eq(lecturerDetails.getId()), any()))
                    .thenReturn(AssignmentSubmissionListResponse.builder().assignmentId(assignmentId).submissions(Collections.emptyList()).build());

            // Student -> 403
            mockMvc.perform(put("/api/v1/assignments/{assignmentId}/submissions/{studentId}/grade", assignmentId, studentId)
                            .with(user(studentDetails))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value(40300));

            // Lecturer -> 200
            mockMvc.perform(put("/api/v1/assignments/{assignmentId}/submissions/{studentId}/grade", assignmentId, studentId)
                            .with(user(lecturerDetails))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true));
        }
    }

    @Nested
    @DisplayName("4. Method-Level RBAC Security Tests (AttendanceController)")
    class AttendanceControllerRbacTests {

        @Test
        @DisplayName("GET /api/v1/attendance-sessions/{sessionId}/live - Student 403 Forbidden, Owner Lecturer 200 OK, Non-owner 403")
        void testGetLiveSessionRbac() throws Exception {
            when(attendanceService.getLiveSession(eq(sessionId), eq(lecturerDetails.getId())))
                    .thenReturn(LiveAttendanceSessionResponse.builder().sessionId(sessionId).status("OPEN").build());

            // Student -> 403
            mockMvc.perform(get("/api/v1/attendance-sessions/{sessionId}/live", sessionId)
                            .with(user(studentDetails)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value(40300));

            // Lecturer -> 200
            mockMvc.perform(get("/api/v1/attendance-sessions/{sessionId}/live", sessionId)
                            .with(user(lecturerDetails)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true));

            // Non-owner lecturer -> 403
            when(attendanceService.getLiveSession(eq(sessionId), eq(lecturerDetails.getId())))
                    .thenThrow(new vn.edu.uit.edulens.exception.AppException(vn.edu.uit.edulens.exception.ErrorCode.FORBIDDEN));
            mockMvc.perform(get("/api/v1/attendance-sessions/{sessionId}/live", sessionId)
                            .with(user(lecturerDetails)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value(40300));
        }

        @Test
        @DisplayName("PUT /api/v1/attendance-sessions/{sessionId}/close - Student 403 Forbidden, Owner Lecturer 200 OK, Non-owner 403")
        void testCloseSessionRbac() throws Exception {
            when(attendanceService.closeSession(eq(sessionId), eq(lecturerDetails.getId())))
                    .thenReturn(LiveAttendanceSessionResponse.builder().sessionId(sessionId).status("CLOSED").build());

            // Student -> 403
            mockMvc.perform(put("/api/v1/attendance-sessions/{sessionId}/close", sessionId)
                            .with(user(studentDetails)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value(40300));

            // Lecturer -> 200
            mockMvc.perform(put("/api/v1/attendance-sessions/{sessionId}/close", sessionId)
                            .with(user(lecturerDetails)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true));

            // Non-owner lecturer -> 403
            when(attendanceService.closeSession(eq(sessionId), eq(lecturerDetails.getId())))
                    .thenThrow(new vn.edu.uit.edulens.exception.AppException(vn.edu.uit.edulens.exception.ErrorCode.FORBIDDEN));
            mockMvc.perform(put("/api/v1/attendance-sessions/{sessionId}/close", sessionId)
                            .with(user(lecturerDetails)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value(40300));
        }
    }

    @Nested
    @DisplayName("5. Verify Duplicate Routes Removed")
    class DuplicateRoutesRemovedTests {

        @Test
        @DisplayName("Verify duplicate methods were removed from controllers")
        void testDuplicateMethodsRemoved() {
            assertThat(AssignmentController.class.getDeclaredMethods())
                    .noneMatch(m -> m.getName().equals("createAssignmentForClass"));
            assertThat(AttendanceController.class.getDeclaredMethods())
                    .noneMatch(m -> m.getName().equals("openSession"));
        }
    }
}
