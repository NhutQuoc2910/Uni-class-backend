package vn.edu.uit.edulens.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.uit.edulens.dto.request.AttendanceLocationRequest;
import vn.edu.uit.edulens.dto.request.GradeSubmissionRequest;
import vn.edu.uit.edulens.dto.request.OpenAttendanceSessionRequest;
import vn.edu.uit.edulens.entity.Assignment;
import vn.edu.uit.edulens.entity.ClassMember;
import vn.edu.uit.edulens.entity.ClassSchedule;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.repository.AssignmentRepository;
import vn.edu.uit.edulens.repository.AttendanceSessionRepository;
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import vn.edu.uit.edulens.repository.ClassScheduleRepository;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.NotificationEventStore;
import vn.edu.uit.edulens.repository.UserRepository;
import vn.edu.uit.edulens.security.CustomUserDetails;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "app.demo.seed-enabled=false",
        "app.lifecycle.scheduler-enabled=false",
        "app.notifications.intent-initial-delay-ms=3600000",
        "spring.jpa.hibernate.ddl-auto=validate"
})
@AutoConfigureMockMvc
@Import(AdminClassArchivePostgresIT.TestTime.class)
@DirtiesContext
class NotificationDeliveryPostgresIT {
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        AdminClassArchivePostgresIT.useDisposableDatabase(registry);
    }

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TransactionTemplate transaction;
    @Autowired private UserRepository users;
    @Autowired private CourseClassRepository classes;
    @Autowired private ClassMemberRepository members;
    @Autowired private AcademicCodeIssuer academicCodes;
    @Autowired private AttendanceService attendance;
    @Autowired private AssignmentRepository assignments;
    @Autowired private AssignmentService assignmentService;
    @Autowired private DeadlineReminderService reminders;
    @Autowired private AttendanceSessionRepository sessions;
    @Autowired private ClassScheduleRepository schedules;
    @Autowired private Clock clock;
    @Autowired private NotificationService notifications;
    @Autowired private NotificationIntentWorker intents;
    @SpyBean private NotificationEventStore events;
    @MockBean(name = "brokerMessagingTemplate") private SimpMessagingTemplate messages;

    private User lecturer;
    private User student;
    private CourseClass course;
    private ClassMember membership;

    @BeforeEach
    void setUp() {
        transaction.executeWithoutResult(status -> {
            lecturer = account(Role.ROLE_LECTURER, "faculty-information-systems");
            student = account(Role.ROLE_STUDENT, "major-information-systems");
            String code = "N-" + UUID.randomUUID().toString().substring(0, 8);
            course = createCourse(lecturer, code);
            membership = members.save(ClassMember.builder().courseClass(course).student(student).build());
        });
    }

    @Test
    void onlyCurrentMemberCanReadAndMarkClassNotifications() throws Exception {
        notifications.notifyUser(student.getEmail(), course.getId(), "Notice", "Latest update", Map.of("type", "GENERAL"));
        intents.dispatch();
        String id = "evt-" + jdbc.queryForObject("select id from notification_event where recipient = ?", UUID.class, student.getEmail());
        mvc.perform(get("/api/v1/notifications").with(user(new CustomUserDetails(student))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].id").value(id));

        notifications.notifyUser(student.getEmail(), course.getId(), "New notice", "Private", Map.of("type", "GENERAL"));
        members.delete(membership);
        intents.dispatch();
        mvc.perform(get("/api/v1/notifications").with(user(new CustomUserDetails(student))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").isEmpty());
        mvc.perform(patch("/api/v1/notifications/{id}/read", id).with(user(new CustomUserDetails(student))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").value(false));
        assertThat(jdbc.queryForObject("select count(*) from notification_event where recipient = ?", Integer.class,
                student.getEmail())).isEqualTo(1);
        verify(messages).convertAndSendToUser(student.getEmail(), "/queue/notifications", Map.of("type", "NOTIFICATIONS_UPDATED"));
        verifyNoMoreInteractions(messages);
    }

    @Test
    void otpConfigurationDoesNotQueueAcademicEmailAndEndedAttendanceIsHidden() throws Exception {
        notifications.notifyUser(student.getEmail(), course.getId(), "Closed attendance", "Old message",
                Map.of("type", "ATTENDANCE_SESSION_OPEN", "sessionId", UUID.randomUUID().toString()));
        intents.dispatch();
        assertThat(jdbc.queryForObject("select email_status from notification_event where recipient = ?", String.class,
                student.getEmail())).isEqualTo("NOT_REQUESTED");
        mvc.perform(get("/api/v1/notifications").with(user(new CustomUserDetails(student))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").isEmpty());
    }

    @Test
    void outboxSendsOnlyCurrentNotificationsToEligibleRecipients() {
        User removed = transaction.execute(status -> {
            User account = account(Role.ROLE_STUDENT, "major-information-systems");
            members.save(ClassMember.builder().courseClass(course).student(account).build());
            return account;
        });
        notifications.notifyUser(removed.getEmail(), course.getId(), "Notice", "", Map.of("type", "GENERAL"));
        intents.dispatch();
        jdbc.update("delete from class_members where class_id = ? and student_id = ?", course.getId(), removed.getId());
        notifications.notifyUser(student.getEmail(), course.getId(), "Notice", "", Map.of("type", "GENERAL"));
        String oldAttendance = UUID.randomUUID().toString();
        notifications.notifyUser(student.getEmail(), course.getId(), "Attendance", "",
                Map.of("type", "ATTENDANCE_SESSION_OPEN", "sessionId", oldAttendance));
        intents.dispatch();
        jdbc.update("update notification_event set email_status = 'PENDING' where recipient in (?, ?)",
                removed.getEmail(), student.getEmail());

        EmailService email = mock(EmailService.class);
        new NotificationOutboxWorker(events, transaction, email).dispatch();

        verify(email).sendNotificationEmail(org.mockito.ArgumentMatchers.eq(student.getEmail()), org.mockito.ArgumentMatchers.eq("Notice"), org.mockito.ArgumentMatchers.contains("Thông báo đến"));
        verifyNoMoreInteractions(email);
        assertThat(jdbc.queryForList("select email_status from notification_event where recipient = ? order by email_status",
                String.class, student.getEmail())).containsExactly("CANCELLED", "SENT");
        assertThat(jdbc.queryForObject("select email_status from notification_event where recipient = ?",
                String.class, removed.getEmail())).isEqualTo("CANCELLED");
    }

    @Test
    void regradeShowsCurrentGradeBeforeTheNewIntentIsDeliveredAndAfterItArrives() throws Exception {
        Assignment assignment = assignment();
        grade(assignment, 4.0, "Điểm cũ");
        intents.dispatch();
        UUID firstEvent = jdbc.queryForObject("select id from notification_event where recipient = ?",
                UUID.class, student.getEmail());
        grade(assignment, 9.5, "Bài tốt");

        mvc.perform(get("/api/v1/notifications").with(user(new CustomUserDetails(student))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.category == 'GRADE')].id").value(contains("evt-" + firstEvent)))
                .andExpect(jsonPath("$.data[?(@.category == 'GRADE')].body")
                        .value(contains("Điểm: 9.5 · Nhận xét: Bài tốt")));
        assertThat(jdbc.queryForList("select body from notification_intent where recipient = ?",
                String.class, student.getEmail())).containsExactly("Mở UniClass để xem điểm.");
        assertThat(jdbc.queryForList("select body from notification_event where recipient = ?",
                String.class, student.getEmail())).containsExactly("Mở UniClass để xem điểm.");

        intents.dispatch();
        mvc.perform(get("/api/v1/notifications").with(user(new CustomUserDetails(student))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.category == 'GRADE')].body")
                        .value(contains("Điểm: 9.5 · Nhận xét: Bài tốt")));
        verify(messages, times(2))
                .convertAndSendToUser(student.getEmail(), "/queue/notifications", Map.of("type", "NOTIFICATIONS_UPDATED"));
    }

    @Test
    void deletingAssignmentHidesSavedGradeAndDiscardsQueuedGrade() throws Exception {
        Assignment assignment = assignment();
        grade(assignment, 4.0, "Điểm cũ");
        intents.dispatch();
        UUID firstEvent = jdbc.queryForObject("select id from notification_event where recipient = ?",
                UUID.class, student.getEmail());
        assertThat(events.maySendEmail(firstEvent)).isTrue();
        grade(assignment, 9.5, "Bài tốt");
        UUID queued = jdbc.queryForObject("select id from notification_intent where recipient = ?",
                UUID.class, student.getEmail());

        assignmentService.deleteAssignment(course.getId(), assignment.getId(), lecturer.getId());

        intents.dispatch();
        mvc.perform(get("/api/v1/notifications").with(user(new CustomUserDetails(student))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").isEmpty());
        assertThat(events.maySendEmail(firstEvent)).isFalse();
        assertThat(jdbc.queryForList("select id from notification_event where recipient = ?", UUID.class,
                student.getEmail())).containsExactly(firstEvent);
        assertThat(jdbc.queryForObject("select count(*) from notification_intent where id = ?",
                Integer.class, queued)).isZero();
        verify(messages).convertAndSendToUser(student.getEmail(), "/queue/notifications", Map.of("type", "NOTIFICATIONS_UPDATED"));
    }

    @Test
    void postgresQueueWriteFailureDoesNotRollBackTheBusinessTransaction() {
        transaction.executeWithoutResult(status -> {
            jdbc.update("update classes set room = 'A01' where id = ?", course.getId());
            notifications.notifyClassStudents(course.getId(), "Queue error", "",
                    Map.of("type", "NEW_ASSIGNMENT", "assignmentId", "x".repeat(101)));
            jdbc.update("update classes set room = 'B02' where id = ?", course.getId());
        });

        assertThat(jdbc.queryForObject("select room from classes where id = ?", String.class,
                course.getId())).isEqualTo("B02");
        assertThat(jdbc.queryForObject("select count(*) from notification_intent where class_id = ?", Integer.class,
                course.getId())).isZero();
    }

    @Test
    void rolledBackBusinessChangeDoesNotProduceALiveOrRestNotification() {
        transaction.executeWithoutResult(status -> {
            jdbc.update("update classes set room='A01' where id=?", course.getId());
            notifications.notifyClassStudents(course.getId(), "Routed notification", "Test", Map.of("type", "NEW_ASSIGNMENT"));
            status.setRollbackOnly();
        });
        intents.dispatch();
        assertThat(jdbc.queryForObject("select room from classes where id=?", String.class, course.getId())).isNull();
        assertThat(jdbc.queryForObject("select count(*) from notification_intent where class_id = ?", Integer.class,
                course.getId())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from notification_event where recipient = ?", Integer.class,
                student.getEmail())).isZero();
        verifyNoInteractions(messages);
    }

    @Test
    void committedBusinessChangeRetainsIntentForRetryWithoutDuplicateEvents() {
        transaction.executeWithoutResult(status -> {
            jdbc.update("update classes set room='A01' where id=?", course.getId());
            notifications.notifyUser(student.getEmail(), course.getId(), "Routed notification", "Test",
                    Map.of("type", "NEW_ASSIGNMENT", "assignmentId", UUID.randomUUID().toString()));
        });
        UUID intentId = jdbc.queryForObject("select id from notification_intent where recipient = ?", UUID.class,
                student.getEmail());
        assertThat(intentId).isNotNull();
        doThrow(new TransientDataAccessResourceException("simulated temporary write failure")).doCallRealMethod()
                .when(events).finishIntent(intentId);

        intents.dispatch();
        assertThat(jdbc.queryForObject("select room from classes where id=?", String.class, course.getId())).isEqualTo("A01");
        assertThat(jdbc.queryForObject("select count(*) from notification_event where recipient = ?", Integer.class,
                student.getEmail())).isZero();
        assertThat(jdbc.queryForObject("select next_attempt > now() from notification_intent where id = ?", Boolean.class,
                intentId)).isTrue();
        verifyNoInteractions(messages);

        jdbc.update("update notification_intent set next_attempt = now() where id = ?", intentId);
        intents.dispatch();
        intents.dispatch();

        assertThat(jdbc.queryForList("select id from notification_event where recipient = ?", UUID.class,
                student.getEmail())).containsExactly(intentId);
        assertThat(jdbc.queryForObject("select count(*) from notification_intent where id = ?", Integer.class,
                intentId)).isZero();
        verify(messages).convertAndSendToUser(student.getEmail(), "/queue/notifications", Map.of("type", "NOTIFICATIONS_UPDATED"));
        verifyNoMoreInteractions(messages);
    }

    @Test
    void opensAttendanceAndSignalsStudentsWhenNotificationQueueCannotWrite() {
        doThrow(new DataAccessResourceFailureException("notification queue unavailable"))
                .when(events).enqueue(anyList(), eq(course.getId()), anyString(), anyString(), anyString(),
                        nullable(String.class), any(Instant.class), anyBoolean());

        var session = attendance.openSession(course.getId(), currentOccurrence(), lecturer.getId());

        assertThat(sessions.findById(session.getSessionId())).isPresent();
        assertThat(session.getStatus()).isEqualTo("OPEN");
        verify(messages).convertAndSendToUser(student.getEmail(), "/queue/notifications", Map.of("type", "NOTIFICATIONS_UPDATED"));
        assertThat(jdbc.queryForObject("select count(*) from notification_intent where class_id = ?", Integer.class,
                course.getId())).isZero();
    }

    @Test
    void currentAttendanceFeedRemainsAvailableToMembersWhenSavedEventReadFails() throws Exception {
        var session = attendance.openSession(course.getId(), currentOccurrence(), lecturer.getId());
        doThrow(new DataAccessResourceFailureException("saved events unavailable"))
                .when(events).listFor(student.getEmail());

        mvc.perform(get("/api/v1/notifications").with(user(new CustomUserDetails(student))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value("att-" + session.getSessionId()));
        mvc.perform(get("/api/v1/notifications")).andExpect(status().isUnauthorized());

        members.delete(membership);
        mvc.perform(get("/api/v1/notifications").with(user(new CustomUserDetails(student))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").isEmpty());
    }

    @Test
    void ordersNotificationsByTimestampDespiteDifferentFractionalPrecision() throws Exception {
        UUID earlier = UUID.randomUUID();
        UUID later = UUID.randomUUID();
        events.insert(earlier, student.getEmail(), course.getId(), "Earlier", "", "GENERAL", null,
                Instant.parse("2026-12-01T10:00:00.100Z"), false);
        events.insert(later, student.getEmail(), course.getId(), "Later", "", "GENERAL", null,
                Instant.parse("2026-12-01T10:00:00.100001Z"), false);

        mvc.perform(get("/api/v1/notifications").with(user(new CustomUserDetails(student))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value("evt-" + later))
                .andExpect(jsonPath("$.data[1].id").value("evt-" + earlier));
    }

    @Test
    void discardedDeadlineIntentCanBeClaimedAgainAfterClassRestore() {
        var assignment = assignments.save(Assignment.builder().courseClass(course).title("Due soon")
                .deadline(Instant.now().plusSeconds(3600)).build());
        reminders.remind();

        jdbc.update("update classes set status = 'ARCHIVED' where id = ?", course.getId());
        intents.dispatch();
        assertThat(jdbc.queryForObject("select count(*) from notification_deadline_claims where assignment_id = ?",
                Integer.class, assignment.getId())).isZero();

        jdbc.update("update classes set status = 'ACTIVE' where id = ?", course.getId());
        reminders.remind();
        intents.dispatch();
        assertThat(jdbc.queryForObject("select count(*) from notification_event where legacy_id = ? and recipient = ?",
                Integer.class, "urgent-" + assignment.getId(), student.getEmail())).isEqualTo(1);
    }

    @Test
    void deadlineReminderUsesADifferentSchedulerThanAttendanceExpiry() throws NoSuchMethodException {
        String deadlineScheduler = DeadlineReminderService.class.getMethod("remind").getAnnotation(Scheduled.class).scheduler();
        String attendanceScheduler = AttendanceExpiryJob.class.getMethod("closeDueSessions").getAnnotation(Scheduled.class).scheduler();
        assertThat(deadlineScheduler).isNotBlank().isNotEqualTo(attendanceScheduler);
    }

    @Test
    void draftRemainsPrivateAndPublishCommitsOfficialScore() {
        Assignment assignment = assignment();
        var draft = assignmentService.gradeSubmission(assignment.getId(), student.getId(), lecturer.getId(),
                GradeSubmissionRequest.builder().score(7.5).feedback("Draft only").action("SAVE_DRAFT").build());
        assertThat(draft.getGradedCount()).isZero();
        assertThat(draft.getSubmissions().get(0).getDraftScore()).isEqualTo(7.5);
        assertThat(draft.getSubmissions().get(0).getScore()).isNull();
        assertThat(assignmentService.getAssignmentDetail(assignment.getId(), student.getId(), Role.ROLE_STUDENT).getScore()).isNull();
        assertThat(jdbc.queryForObject("select count(*) from notification_intent where recipient=?", Integer.class, student.getEmail())).isZero();
        grade(assignment, 8.0, "Official");
        assertThat(assignmentService.getAssignmentDetail(assignment.getId(), student.getId(), Role.ROLE_STUDENT).getScore()).isEqualTo(8.0);
        var revised = assignmentService.gradeSubmission(assignment.getId(), student.getId(), lecturer.getId(),
                GradeSubmissionRequest.builder().score(9.0).action("SAVE_DRAFT").build());
        assertThat(revised.getSubmissions().get(0).getDraftScore()).isEqualTo(9.0);
        assertThat(revised.getSubmissions().get(0).getScore()).isEqualTo(8.0);
        assertThat(assignmentService.getAssignmentDetail(assignment.getId(), student.getId(), Role.ROLE_STUDENT).getScore()).isEqualTo(8.0);
    }

    @Test
    void gradeEmailNamesStudentClassAndAssignmentWithoutScoreOrFeedback() {
        Assignment assignment = assignment();
        grade(assignment, 8.5, "PRIVATE-FEEDBACK-DO-NOT-EMAIL");
        intents.dispatch();
        jdbc.update("update notification_event set email_status = 'PENDING' where recipient = ?", student.getEmail());
        EmailService mail = mock(EmailService.class);
        new NotificationOutboxWorker(events, transaction, mail).dispatch();
        var body = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(mail).sendNotificationEmail(eq(student.getEmail()), eq("Có điểm mới: Final assignment"), body.capture());
        assertThat(body.getValue()).contains(student.getFullName(), student.getStudentId(), course.getCode(),
                course.getName(), assignment.getTitle()).doesNotContain("PRIVATE-FEEDBACK-DO-NOT-EMAIL", "Điểm: 8.5");
    }

    private Assignment assignment() {
        return assignments.save(Assignment.builder().courseClass(course).title("Final assignment")
                .deadline(Instant.now().plusSeconds(86400 * 7)).build());
    }

    private void grade(Assignment assignment, double score, String feedback) {
        assignmentService.gradeSubmission(assignment.getId(), student.getId(), lecturer.getId(),
                GradeSubmissionRequest.builder().score(score).feedback(feedback).build());
    }

    private OpenAttendanceSessionRequest currentOccurrence() {
        LocalDate date = LocalDate.now(clock);
        var schedule = schedules.save(ClassSchedule.builder()
                .courseClass(course).dayOfWeek(date.getDayOfWeek().getValue())
                .startDate(date).endDate(date).startTime(LocalTime.of(9, 0))
                .endTime(LocalTime.of(11, 0)).build());
        return new OpenAttendanceSessionRequest(
                "schedule/" + schedule.getId() + "/" + date,
                new AttendanceLocationRequest(10.87, 106.80, 5.0, false, 0L));
    }

    private CourseClass createCourse(User lecturer, String code) {
        users.flush();
        UUID id = UUID.randomUUID();
        if (Boolean.TRUE.equals(jdbc.queryForObject("select to_regclass('public.semesters') is not null", Boolean.class))) {
            UUID semesterId = UUID.randomUUID();
            String semester = "Notifications " + code;
            jdbc.update("insert into semesters(id, name, status, created_at, updated_at) values (?, ?, 'ACTIVE', now(), now())",
                    semesterId, semester);
            jdbc.update("""
                    insert into classes(id, name, code, invite_code, semester, semester_id, lecturer_id, status, created_at)
                    values (?, 'Notification class', ?, ?, ?, ?, ?, 'ACTIVE', now())
                    """, id, code, code, semester, semesterId, lecturer.getId());
        } else {
            // The notification branch is also tested on its own against the pre-semester schema.
            jdbc.update("""
                    insert into classes(id, name, code, invite_code, semester, lecturer_id, status, created_at)
                    values (?, 'Notification class', ?, ?, 'Notifications', ?, 'ACTIVE', now())
                    """, id, code, code, lecturer.getId());
        }
        return classes.findById(id).orElseThrow();
    }

    private User account(Role role, String unit) {
        var account = User.builder().email(UUID.randomUUID() + "@notification.example.test")
                .fullName("Notification fixture").passwordHash("fixture").role(role).build();
        academicCodes.issue(account, unit, Instant.parse("2093-01-01T00:00:00Z"));
        return users.save(account);
    }
}
