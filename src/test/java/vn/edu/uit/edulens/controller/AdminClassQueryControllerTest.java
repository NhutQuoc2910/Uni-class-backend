package vn.edu.uit.edulens.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import vn.edu.uit.edulens.config.LifecycleClockConfig;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.test.web.servlet.MockMvc;
import vn.edu.uit.edulens.config.SecurityConfig;
import vn.edu.uit.edulens.entity.AttendanceSession;
import vn.edu.uit.edulens.entity.ClassMember;
import vn.edu.uit.edulens.entity.ClassSchedule;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.entity.enums.SessionStatus;
import vn.edu.uit.edulens.repository.AssignmentRepository;
import vn.edu.uit.edulens.repository.AttendanceRecordRepository;
import vn.edu.uit.edulens.repository.AttendanceSessionRepository;
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import vn.edu.uit.edulens.repository.ClassScheduleRepository;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.MaterialRepository;
import vn.edu.uit.edulens.repository.ScheduleExceptionRepository;
import vn.edu.uit.edulens.security.CustomUserDetailsService;
import vn.edu.uit.edulens.security.JwtAuthenticationFilter;
import vn.edu.uit.edulens.security.JwtTokenProvider;
import vn.edu.uit.edulens.service.AdminClassLearningQueryService;
import vn.edu.uit.edulens.service.AdminClassMemberService;
import vn.edu.uit.edulens.service.AdminAttendanceStatsService;
import vn.edu.uit.edulens.service.AttendanceSummaryService;
import vn.edu.uit.edulens.service.AdminClassArchiveService;
import vn.edu.uit.edulens.service.AdminClassQueryService;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest({AdminClassController.class, AdminAttendanceController.class})
@Import({LifecycleClockConfig.class, SecurityConfig.class, JwtAuthenticationFilter.class, AdminClassQueryService.class,
        AdminAttendanceStatsService.class, AttendanceSummaryService.class})
class AdminClassQueryControllerTest {
    @MockBean private AdminClassLearningQueryService classLearning;

    @MockBean private AdminClassMemberService classMembers;
    @MockBean private vn.edu.uit.edulens.service.ClassWriteRequestService writeRequests;

    @MockBean
    private vn.edu.uit.edulens.service.AdminClassManagementService classManagementService;

    @Autowired private MockMvc mvc;
    @MockBean private JwtTokenProvider tokens;
    @MockBean private CustomUserDetailsService users;
    @MockBean private AdminClassArchiveService archive;
    @MockBean private CourseClassRepository classes;
    @MockBean private ClassMemberRepository members;
    @MockBean private AttendanceSessionRepository sessions;
    @MockBean private AssignmentRepository assignments;
    @MockBean private MaterialRepository materials;
    @MockBean private ClassScheduleRepository schedules;
    @MockBean private ScheduleExceptionRepository scheduleExceptions;
    @MockBean private AttendanceRecordRepository records;

    @Test
    @SuppressWarnings("unchecked")
    void returnsAvailableSemestersEvenOnEmptyPage() throws Exception {
        when(classes.findAll(any(Specification.class), any(Pageable.class))).thenAnswer(call -> {
            Pageable page = call.getArgument(1);
            assertThat(page.getSort().stream().map(order -> order.getProperty()).toList())
                    .containsExactly("code", "id");
            return Page.empty(page);
        });
        when(classes.findAvailableSemesters()).thenReturn(List.of("HK2", "HK1"));

        for (String route : List.of("classes", "attendance-by-class")) {
            mvc.perform(get("/api/v1/admin/" + route).with(user("admin").roles("ADMIN"))
                            .param("semester", "HK1").param("page", "4").param("size", "10"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.items").isEmpty())
                    .andExpect(jsonPath("$.data.availableSemesters[0]").value("HK2"))
                    .andExpect(jsonPath("$.data.page").value(4))
                    .andExpect(jsonPath("$.data.size").value(10));
        }
    }

    @Test
    void queryRejectsInvalidStatusesAndMissingClass() throws Exception {
        mvc.perform(get("/api/v1/admin/classes").with(user("admin").roles("ADMIN"))
                        .param("status", "WRONG"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/admin/classes/" + UUID.randomUUID()).with(user("admin").roles("ADMIN")))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/admin/attendance-by-class").with(user("student").roles("STUDENT")))
                .andExpect(status().isForbidden());
    }

    @Test
    void detailKeepsLegacySessionCountsWithoutInferringClassAbsences() throws Exception {
        UUID classId = UUID.randomUUID();
        User lecturer = User.builder().id(UUID.randomUUID()).fullName("TS. Minh An").build();
        CourseClass course = CourseClass.builder()
                .id(classId).code("NT118").name("Phát triển ứng dụng").semester("HK1")
                .room("B3.04").inviteCode("NT118X").status(ClassStatus.ACTIVE).lecturer(lecturer)
                .createdAt(Instant.parse("2026-09-01T00:00:00Z")).build();

        Instant t1 = Instant.parse("2026-10-01T08:00:00Z");
        Instant t2 = Instant.parse("2026-10-08T08:00:00Z");
        Instant t3 = Instant.parse("2026-10-15T08:00:00Z");
        Instant t4 = Instant.parse("2026-10-22T08:00:00Z");
        Instant t5 = Instant.parse("2026-10-29T08:00:00Z");

        User borderSafe = User.builder().id(UUID.randomUUID()).fullName("Nguyễn An")
                .email("an@uniclass.app").studentId("24520001").build();
        User lateWarning = User.builder().id(UUID.randomUUID()).fullName("Trần Bình")
                .email("binh@uniclass.app").studentId("24520002").build();

        List<ClassMember> classMembers = List.of(
                ClassMember.builder().id(UUID.randomUUID()).courseClass(course).student(borderSafe).joinedAt(t1).build(),
                ClassMember.builder().id(UUID.randomUUID()).courseClass(course).student(lateWarning).joinedAt(t3).build()
        );
        List<AttendanceSession> classSessions = List.of(
                AttendanceSession.builder().id(UUID.randomUUID()).courseClass(course).status(SessionStatus.CLOSED).createdAt(t5).build(),
                AttendanceSession.builder().id(UUID.randomUUID()).courseClass(course).status(SessionStatus.CLOSED).createdAt(t4).build(),
                AttendanceSession.builder().id(UUID.randomUUID()).courseClass(course).status(SessionStatus.CLOSED).createdAt(t3).build(),
                AttendanceSession.builder().id(UUID.randomUUID()).courseClass(course).status(SessionStatus.CLOSED).createdAt(t2).build(),
                AttendanceSession.builder().id(UUID.randomUUID()).courseClass(course).status(SessionStatus.CLOSED).createdAt(t1).build(),
                AttendanceSession.builder().id(UUID.randomUUID()).courseClass(course).status(SessionStatus.OPEN).createdAt(t5.plusSeconds(3600)).build()
        );

        List<AttendanceRecordRepository.PresentSessionStudent> presentRows = List.of(
                presentRow(classSessions.get(4).getId(), borderSafe.getId()),
                presentRow(classSessions.get(3).getId(), borderSafe.getId()),
                presentRow(classSessions.get(2).getId(), borderSafe.getId()),
                presentRow(classSessions.get(1).getId(), borderSafe.getId()),
                // lateWarning joined at t3 and eligible for 3 closed sessions with a single recorded presence
                presentRow(classSessions.get(2).getId(), lateWarning.getId())
        );

        ClassSchedule sunday = ClassSchedule.builder().id(UUID.randomUUID()).courseClass(course)
                .dayOfWeek(7).startTime(LocalTime.of(13, 30)).endTime(LocalTime.of(16, 0))
                .room("C1.02").startDate(LocalDate.of(2026, 9, 1)).endDate(LocalDate.of(2026, 12, 31)).build();
        ClassSchedule monday = ClassSchedule.builder().id(UUID.randomUUID()).courseClass(course)
                .dayOfWeek(1).startTime(LocalTime.of(7, 30)).endTime(LocalTime.of(10, 0))
                .room("B3.04").startDate(LocalDate.of(2026, 9, 1)).endDate(LocalDate.of(2026, 12, 31)).build();

        when(classes.findById(classId)).thenReturn(Optional.of(course));
        when(members.countByCourseClassId(classId)).thenReturn(2L);
        when(sessions.summarizeClosedAttendance(anyCollection())).thenReturn(List.of());
        when(assignments.countByCourseClassId(classId)).thenReturn(3L);
        when(materials.countByCourseClassId(classId)).thenReturn(4L);
        when(sessions.countByCourseClassIdAndStatus(classId, SessionStatus.OPEN)).thenReturn(1L);
        when(schedules.findByCourseClassId(classId)).thenReturn(List.of(sunday, monday));
        when(members.findWithStudentByCourseClassId(classId)).thenReturn(classMembers);
        when(sessions.findByCourseClassIdOrderByCreatedAtDesc(classId)).thenReturn(classSessions);
        when(records.findPresentSessionStudentsByClassId(classId)).thenReturn(presentRows);

        mvc.perform(get("/api/v1/admin/classes/" + classId).with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.inviteCode").value("NT118X"))
                .andExpect(jsonPath("$.data.assignmentCount").value(3))
                .andExpect(jsonPath("$.data.materialCount").value(4))
                .andExpect(jsonPath("$.data.openSessionCount").value(1))
                .andExpect(jsonPath("$.data.schedules[0].dayOfWeek").value(1))
                .andExpect(jsonPath("$.data.schedules[1].dayOfWeek").value(7))
                .andExpect(jsonPath("$.data.members[0].fullName").value("Nguyễn An"))
                .andExpect(jsonPath("$.data.members[0].studentCode").value("24520001"))
                .andExpect(jsonPath("$.data.members[0].eligibleSessionCount").value(5))
                .andExpect(jsonPath("$.data.members[0].presentCount").value(4))
                .andExpect(jsonPath("$.data.members[0].attendanceSummary.rate").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.data.members[0].absenceWarning").value(false))
                .andExpect(jsonPath("$.data.members[1].fullName").value("Trần Bình"))
                .andExpect(jsonPath("$.data.members[1].studentCode").value("24520002"))
                .andExpect(jsonPath("$.data.members[1].eligibleSessionCount").value(3))
                .andExpect(jsonPath("$.data.members[1].presentCount").value(1))
                .andExpect(jsonPath("$.data.members[1].attendanceSummary.recordedAbsentCount").value(0))
                .andExpect(jsonPath("$.data.members[1].absenceWarning").value(false));
    }

    private AttendanceRecordRepository.PresentSessionStudent presentRow(UUID sessionId, UUID studentId) {
        AttendanceRecordRepository.PresentSessionStudent row = mock(AttendanceRecordRepository.PresentSessionStudent.class);
        when(row.getSessionId()).thenReturn(sessionId);
        when(row.getStudentId()).thenReturn(studentId);
        return row;
    }
}
