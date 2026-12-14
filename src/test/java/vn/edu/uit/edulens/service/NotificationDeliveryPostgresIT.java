package vn.edu.uit.edulens.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.uit.edulens.dto.request.AttendanceCheckInRequest;
import vn.edu.uit.edulens.dto.request.AttendanceLocationRequest;
import vn.edu.uit.edulens.dto.request.CreateMaterialRequest;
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
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.hamcrest.Matchers.contains;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "app.demo.seed-enabled=false",
        "app.lifecycle.scheduler-enabled=false",
        "app.notifications.intent-initial-delay-ms=3600000",
        "app.notifications.email-enabled=false",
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
    @Autowired private ObjectMapper json;
    @SpyBean private JdbcTemplate jdbc;
    @Autowired private TransactionTemplate transaction;
    @Autowired private UserRepository users;
    @Autowired private CourseClassRepository classes;
    @Autowired private ClassMemberRepository members;
    @Autowired private ClassService classService;
    @Autowired private AdminClassMemberService roster;
    @Autowired private AcademicCodeIssuer academicCodes;
    @Autowired private AttendanceService attendance;
    @Autowired private AssignmentRepository assignments;
    @Autowired private vn.edu.uit.edulens.repository.MaterialRepository materials;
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
        clearDeliveryQueues();
        transaction.executeWithoutResult(status -> {
            lecturer = account(Role.ROLE_LECTURER, "faculty-information-systems");
            student = account(Role.ROLE_STUDENT, "major-information-systems");
            String code = "N-" + UUID.randomUUID().toString().substring(0, 8);
            course = createCourse(lecturer, code);
            membership = members.save(ClassMember.builder().courseClass(course).student(student).build());
        });
    }

    @AfterEach
    void tearDown() {
        clearDeliveryQueues();
    }

    // Workers drain global queues, while the test methods use unique recipients.
    // A unique recipient alone does not isolate broker or mail mock interactions.
    // All PostgresIT classes run serially against the disposable CI database.
    private void clearDeliveryQueues() {
        String database = jdbc.queryForObject("select current_database()", String.class);
        if (!"uniclass_admin_test".equals(database)) {
            throw new IllegalStateException("Notification test cleanup requires uniclass_admin_test");
        }
        transaction.executeWithoutResult(status -> {
            jdbc.update("delete from notification_intent");
            jdbc.update("delete from notification_event where email_status = 'PENDING'");
        });
    }

    @Test
    void onlyCurrentMemberCanReadAndMarkClassNotifications() throws Exception {
        notifications.notifyUser(student.getEmail(), course.getId(), "Notice", "Latest update", Map.of("type", "GENERAL"));
        intents.dispatch();
        String id = "evt-" + jdbc.queryForObject("select id from notification_event where recipient = ?", UUID.class, student.getEmail());
        mvc.perform(get("/api/v1/notifications").with(user(new CustomUserDetails(student))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].id").value(id))
                .andExpect(jsonPath("$.data[0].target.type").value("CLASS"))
                .andExpect(jsonPath("$.data[0].target.classId").value(course.getId().toString()));
        mvc.perform(patch("/api/v1/notifications/{id}/read", id).with(user(new CustomUserDetails(student))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").value(true));
        mvc.perform(get("/api/v1/notifications").with(user(new CustomUserDetails(student))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].unread").value(false));
        mvc.perform(patch("/api/v1/notifications/{id}/read", id).param("unread", "true").with(user(new CustomUserDetails(student))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").value(true));
        mvc.perform(get("/api/v1/notifications").with(user(new CustomUserDetails(student))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].unread").value(true));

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

        verify(email).sendNotificationEmail(student.getEmail());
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
        UUID assignmentId = assignment().getId();
        transaction.executeWithoutResult(status -> {
            jdbc.update("update classes set room='A01' where id=?", course.getId());
            notifications.notifyUser(student.getEmail(), course.getId(), "Routed notification", "Test",
                    Map.of("type", "NEW_ASSIGNMENT", "assignmentId", assignmentId.toString()));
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
                .when(events).enqueueClassStudents(eq(course.getId()), anyString(), anyString(), anyString(),
                        nullable(String.class), any(Instant.class), anyBoolean());

        var session = attendance.openSession(course.getId(), currentOccurrence(), lecturer.getId());

        assertThat(sessions.findById(session.getSessionId())).isPresent();
        assertThat(session.getStatus()).isEqualTo("OPEN");
        verify(messages).convertAndSendToUser(student.getEmail(), "/queue/notifications", Map.of("type", "NOTIFICATIONS_UPDATED"));
        assertThat(jdbc.queryForObject("select count(*) from notification_intent where class_id = ?", Integer.class,
                course.getId())).isZero();
    }

    @Test
    void savedAttendanceCanBeMarkedUnreadAfterCheckIn() throws Exception {
        var session = attendance.openSession(course.getId(), currentOccurrence(), lecturer.getId());
        intents.dispatch();
        String id = "evt-" + jdbc.queryForObject("select id from notification_event where recipient = ?",
                UUID.class, student.getEmail());
        attendance.checkIn(student.getId(), new AttendanceCheckInRequest(session.getSessionId(), "fixture-device",
                new AttendanceLocationRequest(10.87, 106.80, 5.0, false, 0L)));

        mvc.perform(patch("/api/v1/notifications/{id}/read", id).with(user(new CustomUserDetails(student))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").value(true));
        mvc.perform(get("/api/v1/notifications").with(user(new CustomUserDetails(student))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].unread").value(false));
        mvc.perform(patch("/api/v1/notifications/{id}/read", id).param("unread", "true")
                        .with(user(new CustomUserDetails(student))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").value(true));
        mvc.perform(get("/api/v1/notifications").with(user(new CustomUserDetails(student))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].id").value(id))
                .andExpect(jsonPath("$.data[0].unread").value(true));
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
    void savedScheduleAndSubmissionKeepTheirNavigationTargets() throws Exception {
        var assignment = assignments.save(Assignment.builder().courseClass(course).title("Bài nộp")
                .deadline(Instant.now().plusSeconds(7200)).build());
        var exceptionId = UUID.randomUUID();
        notifications.notifyUser(student.getEmail(), course.getId(), "Lịch đổi", "",
                Map.of("type", "SCHEDULE", "exceptionId", exceptionId.toString()));
        notifications.notifyUser(lecturer.getEmail(), course.getId(), "Bài nộp mới", "",
                Map.of("type", "SUBMISSION", "assignmentId", assignment.getId().toString()));
        var material = materials.save(vn.edu.uit.edulens.entity.Material.builder().courseClass(course)
                .title("Đề cương").fileType("PDF").fileUrl("https://example.test/file.pdf").build());
        var announcement = materials.save(vn.edu.uit.edulens.entity.Material.builder().courseClass(course)
                .title("Thông báo khẩn").fileType("URGENT_ANNOUNCEMENT").fileUrl("Nội dung").build());
        notifications.notifyUser(student.getEmail(), course.getId(), "Đề cương", "",
                Map.of("type", "MATERIAL", "materialId", material.getId().toString()));
        notifications.notifyUser(student.getEmail(), course.getId(), "Thông báo khẩn", "",
                Map.of("type", "URGENT_ANNOUNCEMENT", "materialId", announcement.getId().toString()));
        intents.dispatch();

        mvc.perform(get("/api/v1/notifications").with(user(new CustomUserDetails(student))))
                .andExpect(jsonPath("$.data[?(@.title == 'Lịch đổi')].target.type",
                        org.hamcrest.Matchers.contains("SCHEDULE")))
                .andExpect(jsonPath("$.data[?(@.title == 'Lịch đổi')].target.itemId",
                        org.hamcrest.Matchers.contains(exceptionId.toString())))
                .andExpect(jsonPath("$.data[?(@.target.type == 'MATERIAL')].target.itemId",
                        org.hamcrest.Matchers.contains(material.getId().toString())))
                .andExpect(jsonPath("$.data[?(@.target.type == 'ANNOUNCEMENT')].target.itemId",
                        org.hamcrest.Matchers.contains(announcement.getId().toString())));
        mvc.perform(get("/api/v1/notifications").with(user(new CustomUserDetails(lecturer))))
                .andExpect(jsonPath("$.data[?(@.title == 'Bài nộp mới')].target.type",
                        org.hamcrest.Matchers.contains("SUBMISSION")))
                .andExpect(jsonPath("$.data[?(@.title == 'Bài nộp mới')].target.itemId",
                        org.hamcrest.Matchers.contains(assignment.getId().toString())));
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
    void explicitGradeRequestsRequireReviewVersions() throws Exception {
        var assignment = assignment();
        performGrade(assignment, student, Map.of("action", "SAVE_DRAFT", "score", 8))
                .andExpect(status().isBadRequest());
        performGrade(assignment, student, Map.of("action", "PUBLISH_ONE", "score", 8))
                .andExpect(status().isBadRequest());
        var missingSaveVersion = gradingRequest(assignment, student, "SAVE_DRAFT", 8);
        missingSaveVersion.remove("draftVersion");
        performGrade(assignment, student, missingSaveVersion).andExpect(status().isBadRequest());
        var missingDraftVersion = gradingRequest(assignment, student, "PUBLISH_ONE", 8);
        missingDraftVersion.remove("draftVersion");
        performGrade(assignment, student, missingDraftVersion).andExpect(status().isBadRequest());
        var missingBatchVersion = gradingRequest(assignment, student, "PUBLISH_ALL", 8);
        missingBatchVersion.remove("draftBatchVersion");
        performGrade(assignment, student, missingBatchVersion).andExpect(status().isBadRequest());
        assertThat(gradingRow(assignment, student).path("score").isNull()).isTrue();
        assertThat(gradingRow(assignment, student).path("draftScore").isNull()).isTrue();
    }

    @Test
    void staleDraftSaveRejectsResubmissionAfterTheLecturerReadsTheRow() throws Exception {
        var assignment = assignment();
        grade(assignment, 6.0, "Official");
        var request = gradingRequest(assignment, student, "SAVE_DRAFT", 8);
        jdbc.update("""
                update submissions
                set submitted_at = submitted_at + interval '1 minute', file_url = 'https://example.test/replacement.pdf'
                where assignment_id = ? and student_id = ?
                """, assignment.getId(), student.getId());

        performGrade(assignment, student, request).andExpect(status().isConflict());
        assertThat(gradingRow(assignment, student).path("draftScore").isNull()).isTrue();
        performGrade(assignment, student, gradingRequest(assignment, student, "SAVE_DRAFT", 9))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.submissions[0].draftScore").value(9.0));
    }

    @Test
    void staleDraftSaveRejectsFirstSubmissionAfterTheLecturerReadsTheRow() throws Exception {
        var assignment = assignment();
        var request = gradingRequest(assignment, student, "SAVE_DRAFT", 8);
        jdbc.update("""
                insert into submissions(id, assignment_id, student_id, file_url, submitted_at)
                values (?, ?, ?, 'https://example.test/first.pdf', now())
                """, UUID.randomUUID(), assignment.getId(), student.getId());

        performGrade(assignment, student, request).andExpect(status().isConflict());
        assertThat(gradingRow(assignment, student).path("draftScore").isNull()).isTrue();
        performGrade(assignment, student, gradingRequest(assignment, student, "SAVE_DRAFT", 9))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.submissions[0].draftScore").value(9.0));
    }

    @Test
    void legacyGradeRetryKeepsANewDraftForTheSelectedStudent() throws Exception {
        var assignment = assignment();
        grade(assignment, 6.0, "Official");
        performGrade(assignment, student, gradingRequest(assignment, student, "SAVE_DRAFT", 9))
                .andExpect(status().isOk());
        grade(assignment, 6.0, "Official");

        var row = gradingRow(assignment, student);
        assertThat(row.path("score").asDouble()).isEqualTo(6.0);
        assertThat(row.path("draftScore").asDouble()).isEqualTo(9.0);
        assertThat(jdbc.queryForObject("select count(*) from notification_intent where recipient = ?",
                Integer.class, student.getEmail())).isEqualTo(1);
    }

    @Test
    void savingFromAnOlderViewCannotOverwriteTheFirstDraft() throws Exception {
        var assignment = assignment();
        var first = gradingRequest(assignment, student, "SAVE_DRAFT", 7);
        first.put("feedback", "First session");
        var stale = gradingRequest(assignment, student, "SAVE_DRAFT", 9);
        stale.put("feedback", "Second session");

        performGrade(assignment, student, first).andExpect(status().isOk());
        performGrade(assignment, student, stale).andExpect(status().isConflict());

        var row = gradingRow(assignment, student);
        assertThat(row.path("draftScore").asDouble()).isEqualTo(7.0);
        assertThat(row.path("draftFeedback").asText()).isEqualTo("First session");
    }

    @Test
    void savingFromAnOlderViewCannotReplaceAnUpdatedDraft() throws Exception {
        var assignment = assignment();
        performGrade(assignment, student, gradingRequest(assignment, student, "SAVE_DRAFT", 7))
                .andExpect(status().isOk());
        var stale = gradingRequest(assignment, student, "SAVE_DRAFT", 8);

        performGrade(assignment, student, gradingRequest(assignment, student, "SAVE_DRAFT", 9))
                .andExpect(status().isOk());
        performGrade(assignment, student, stale).andExpect(status().isConflict());
        assertThat(gradingRow(assignment, student).path("draftScore").asDouble()).isEqualTo(9.0);
    }

    @Test
    void publishingOneRejectsADraftSavedAfterTheRowWasReviewed() throws Exception {
        var assignment = assignment();
        grade(assignment, 6.0, "Official");
        var approved = gradingRequest(assignment, student, "PUBLISH_ONE", 8);

        performGrade(assignment, student, gradingRequest(assignment, student, "SAVE_DRAFT", 9))
                .andExpect(status().isOk());
        performGrade(assignment, student, approved).andExpect(status().isConflict());

        var row = gradingRow(assignment, student);
        assertThat(row.path("score").asDouble()).isEqualTo(6.0);
        assertThat(row.path("draftScore").asDouble()).isEqualTo(9.0);
        assertThat(jdbc.queryForObject("select count(*) from notification_intent where recipient = ?",
                Integer.class, student.getEmail())).isEqualTo(1);
    }

    @Test
    void publishingOneRejectsAnIdenticalDraftResaveAfterReview() throws Exception {
        var assignment = assignment();
        performGrade(assignment, student, gradingRequest(assignment, student, "SAVE_DRAFT", 7))
                .andExpect(status().isOk());
        var approved = gradingRequest(assignment, student, "PUBLISH_ONE", 7);

        performGrade(assignment, student, gradingRequest(assignment, student, "SAVE_DRAFT", 7))
                .andExpect(status().isOk());
        performGrade(assignment, student, approved).andExpect(status().isConflict());

        var row = gradingRow(assignment, student);
        assertThat(row.path("score").isNull()).isTrue();
        assertThat(row.path("draftScore").asDouble()).isEqualTo(7.0);
        performGrade(assignment, student, gradingRequest(assignment, student, "PUBLISH_ONE", 7))
                .andExpect(status().isOk());
    }

    @Test
    void repeatingBulkPublishAfterAnIdenticalDraftWasSavedDoesNotPublishIt() throws Exception {
        var assignment = assignment();
        var second = addGradingStudent();
        grade(assignment, 6.0, "Official");
        performGrade(assignment, second, gradingRequest(assignment, second, "SAVE_DRAFT", 7))
                .andExpect(status().isOk());

        var approvedBatch = gradingRequest(assignment, student, "PUBLISH_ALL", 8);
        performGrade(assignment, student, approvedBatch).andExpect(status().isOk());
        performGrade(assignment, second, gradingRequest(assignment, second, "SAVE_DRAFT", 7))
                .andExpect(status().isOk());
        performGrade(assignment, student, approvedBatch).andExpect(status().isConflict());

        var row = gradingRow(assignment, second);
        assertThat(row.path("score").asDouble()).isEqualTo(7.0);
        assertThat(row.path("draftScore").asDouble()).isEqualTo(7.0);
    }

    @Test
    void savingIdenticalContentInvalidatesAnUnpublishedBatch() throws Exception {
        var assignment = assignment();
        var second = addGradingStudent();
        performGrade(assignment, second, gradingRequest(assignment, second, "SAVE_DRAFT", 7))
                .andExpect(status().isOk());
        var approvedBatch = gradingRequest(assignment, student, "PUBLISH_ALL", 8);

        performGrade(assignment, second, gradingRequest(assignment, second, "SAVE_DRAFT", 7))
                .andExpect(status().isOk());
        performGrade(assignment, student, approvedBatch).andExpect(status().isConflict());

        assertThat(gradingRow(assignment, second).path("score").isNull()).isTrue();
        assertThat(gradingRow(assignment, second).path("draftScore").asDouble()).isEqualTo(7.0);
    }

    @Test
    void withdrawalOfTheUnsubmittedSelectedStudentInvalidatesABulkApproval() throws Exception {
        var assignment = assignment();
        performGrade(assignment, student, gradingRequest(assignment, student, "SAVE_DRAFT", 7))
                .andExpect(status().isOk());
        var approvedBatch = gradingRequest(assignment, student, "PUBLISH_ALL", 7);

        roster.remove(UUID.randomUUID(), course.getId(), student.getId());
        performGrade(assignment, student, approvedBatch).andExpect(status().isConflict());

        assertThat(jdbc.queryForObject("select count(*) from submissions where assignment_id = ?",
                Integer.class, assignment.getId())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from grade_drafts where assignment_id = ?",
                Integer.class, assignment.getId())).isEqualTo(1);
    }

    @Test
    void concurrentRequestsCannotConsumeTheSameBatchTwice() throws Exception {
        var assignment = assignment();
        var second = addGradingStudent();
        grade(assignment, 6.0, "Official");
        performGrade(assignment, second, gradingRequest(assignment, second, "SAVE_DRAFT", 7))
                .andExpect(status().isOk());
        var approvedBatch = gradingRequest(assignment, student, "PUBLISH_ALL", 8);

        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        java.util.concurrent.Callable<Integer> gradeOnce = () -> {
            ready.countDown();
            if (!start.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timed out waiting to publish");
            }
            return performGrade(assignment, student, approvedBatch).andReturn().getResponse().getStatus();
        };
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(gradeOnce);
            var secondRequest = executor.submit(gradeOnce);
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(java.util.List.of(first.get(10, TimeUnit.SECONDS), secondRequest.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 409);
        }

        assertThat(gradingRow(assignment, second).path("score").asDouble()).isEqualTo(7.0);
        assertThat(gradingRow(assignment, second).path("draftScore").isNull()).isTrue();
    }

    @Test
    void draftRemainsPrivateAndPublishCommitsOfficialScore() throws Exception {
        Assignment assignment = assignment();
        var draftRequest = gradingRequest(assignment, student, "SAVE_DRAFT", 7.5);
        draftRequest.put("feedback", "Draft only");
        performGrade(assignment, student, draftRequest)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.gradedCount").value(0))
                .andExpect(jsonPath("$.data.submissions[0].draftScore").value(7.5));
        assertThat(gradingRow(assignment, student).path("score").isNull()).isTrue();
        assertThat(assignmentService.getAssignmentDetail(assignment.getId(), student.getId(), Role.ROLE_STUDENT).getScore()).isNull();
        assertThat(jdbc.queryForObject("select count(*) from notification_intent where recipient=?", Integer.class, student.getEmail())).isZero();

        var publishRequest = gradingRequest(assignment, student, "PUBLISH_ONE", 8.0);
        publishRequest.put("feedback", "Official");
        var published = performGrade(assignment, student, publishRequest)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.gradedCount").value(1))
                .andReturn().getResponse();
        var publishedRow = json.readTree(published.getContentAsByteArray()).path("data").path("submissions").get(0);
        assertThat(publishedRow.path("submissionVersion").asText())
                .isNotBlank().isEqualTo(gradingRow(assignment, student).path("submissionVersion").asText());
        intents.dispatch();
        mvc.perform(get("/api/v1/notifications").with(user(new CustomUserDetails(student))))
                .andExpect(jsonPath("$.data[?(@.category == 'GRADE')].target.itemId",
                        org.hamcrest.Matchers.contains(assignment.getId().toString())));
        assertThat(assignmentService.getAssignmentDetail(assignment.getId(), student.getId(), Role.ROLE_STUDENT).getScore()).isEqualTo(8.0);

        performGrade(assignment, student, gradingRequest(assignment, student, "SAVE_DRAFT", 9))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.submissions[0].draftScore").value(9.0))
                .andExpect(jsonPath("$.data.submissions[0].score").value(8.0));
        assertThat(assignmentService.getAssignmentDetail(assignment.getId(), student.getId(), Role.ROLE_STUDENT).getScore()).isEqualTo(8.0);
    }

    @Test
    void gradeEmailNamesStudentClassAndAssignmentWithoutScoreOrFeedback() {
        Assignment assignment = assignment();
        grade(assignment, 8.5, "PRIVATE-FEEDBACK-DO-NOT-EMAIL");
        intents.dispatch();
        jdbc.update("update notification_event set email_status = 'PENDING' where recipient = ?", student.getEmail());
        EmailService mail = mock(EmailService.class);
        var worker = new NotificationOutboxWorker(events, transaction, mail);
        org.springframework.test.util.ReflectionTestUtils.setField(worker, "detailedEmailEnabled", true);
        worker.dispatch();
        var body = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(mail).sendNotificationEmail(eq(student.getEmail()), eq("Có điểm mới: Final assignment"), body.capture());
        assertThat(body.getValue()).contains(student.getFullName(), student.getStudentId(), course.getCode(),
                course.getName(), assignment.getTitle()).doesNotContain("PRIVATE-FEEDBACK-DO-NOT-EMAIL", "Điểm: 8.5");
    }

    @Test
    void identicalGradeRetriesOnlyUntilIntentIsAccepted() {
        Assignment assignment = assignment();
        doThrow(new DataAccessResourceFailureException("temporary queue outage")).doCallRealMethod()
                .when(events).enqueue(anyList(), eq(course.getId()), anyString(), anyString(), eq("GRADE"),
                        anyString(), any(Instant.class), anyBoolean());
        grade(assignment, 8.0, "Same feedback");
        assertThat(jdbc.queryForObject("select grade_notification_pending from submissions where assignment_id=?", Boolean.class, assignment.getId())).isTrue();
        assertThat(jdbc.queryForObject("select count(*) from notification_intent where class_id=?", Integer.class, course.getId())).isZero();
        grade(assignment, 8.0, "Same feedback");
        assertThat(jdbc.queryForObject("select grade_notification_pending from submissions where assignment_id=?", Boolean.class, assignment.getId())).isFalse();
        grade(assignment, 8.0, "Same feedback");
        assertThat(jdbc.queryForObject("select count(*) from notification_intent where class_id=?", Integer.class, course.getId())).isEqualTo(1);
    }

    @Test
    void legacyFlagsPublishOnlyRequestedStudentAndExplicitBulkConsumesCurrentDrafts() throws Exception {
        Assignment assignment = assignment();
        User second = addGradingStudent();
        performGrade(assignment, second, gradingRequest(assignment, second, "SAVE_DRAFT", 7))
                .andExpect(status().isOk());
        for (boolean legacyFlag : new boolean[]{false, true}) {
            var result = assignmentService.gradeSubmission(assignment.getId(), student.getId(), lecturer.getId(),
                    GradeSubmissionRequest.builder().score(8.0).publishAll(legacyFlag).build());
            assertThat(result.getGradedCount()).isEqualTo(1);
            assertThat(assignmentService.getAssignmentDetail(assignment.getId(), second.getId(), Role.ROLE_STUDENT).getScore()).isNull();
        }
        performGrade(assignment, student, gradingRequest(assignment, student, "PUBLISH_ALL", 8))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.gradedCount").value(2));
        assertThat(assignmentService.getAssignmentDetail(assignment.getId(), second.getId(), Role.ROLE_STUDENT).getScore()).isEqualTo(7.0);
    }

    @Test
    void resubmissionRequiresReconfirmationBeforeDraftCanBePublished() throws Exception {
        Assignment assignment = assignment();
        grade(assignment, 6.0, "Official");
        performGrade(assignment, student, gradingRequest(assignment, student, "SAVE_DRAFT", 8))
                .andExpect(status().isOk());
        jdbc.update("update submissions set submitted_at=submitted_at + interval '1 minute', file_url='https://example.test/new.pdf' where assignment_id=?", assignment.getId());
        performGrade(assignment, student, gradingRequest(assignment, student, "PUBLISH_ALL", 8))
                .andExpect(status().isConflict());
        assertThat(assignmentService.getAssignmentDetail(assignment.getId(), student.getId(), Role.ROLE_STUDENT).getScore()).isEqualTo(6.0);
        assertThat(jdbc.queryForObject("select count(*) from grade_drafts where assignment_id=?", Integer.class, assignment.getId())).isEqualTo(1);
        performGrade(assignment, student, gradingRequest(assignment, student, "SAVE_DRAFT", 9))
                .andExpect(status().isOk());
        performGrade(assignment, student, gradingRequest(assignment, student, "PUBLISH_ONE", 9))
                .andExpect(status().isOk());
        assertThat(assignmentService.getAssignmentDetail(assignment.getId(), student.getId(), Role.ROLE_STUDENT).getScore()).isEqualTo(9.0);
    }

    @Test
    void draftsFromBeforeTheVersionMigrationRequireAnotherReview() throws Exception {
        var assignment = assignment();
        performGrade(assignment, student, gradingRequest(assignment, student, "SAVE_DRAFT", 8))
                .andExpect(status().isOk());
        jdbc.update("update grade_drafts set revision = null where assignment_id = ? and student_id = ?",
                assignment.getId(), student.getId());

        performGrade(assignment, student, gradingRequest(assignment, student, "PUBLISH_ONE", 8))
                .andExpect(status().isConflict());
        performGrade(assignment, student, gradingRequest(assignment, student, "SAVE_DRAFT", 8))
                .andExpect(status().isOk());
        performGrade(assignment, student, gradingRequest(assignment, student, "PUBLISH_ONE", 8))
                .andExpect(status().isOk());
    }

    @Test
    void removedMaterialIsNotListedOrSentAndPendingIntentIsDiscarded() {
        var material = materials.save(vn.edu.uit.edulens.entity.Material.builder().courseClass(course)
                .title("Withdrawn material").fileUrl("https://example.test/file.pdf").fileType("PDF").build());
        var payload = Map.of("type", "MATERIAL", "materialId", material.getId().toString());
        notifications.notifyUser(student.getEmail(), course.getId(), material.getTitle(), "New material", payload);
        intents.dispatch();
        var id = jdbc.queryForObject("select id from notification_event where recipient=?", UUID.class, student.getEmail());
        assertThat(events.listFor(student.getEmail())).hasSize(1);
        notifications.notifyUser(student.getEmail(), course.getId(), material.getTitle(), "New material", payload);
        materials.delete(material);
        assertThat(events.listFor(student.getEmail())).isEmpty();
        assertThat(events.maySendEmail(id)).isFalse();
        assertThat(events.markRead(id, student.getEmail(), false)).isFalse();
        intents.dispatch();
        assertThat(jdbc.queryForObject("select count(*) from notification_intent where class_id=?", Integer.class, course.getId())).isZero();
        jdbc.update("update notification_event set email_status='PENDING' where id=?", id);
        var mail = mock(EmailService.class);
        new NotificationOutboxWorker(events, transaction, mail).dispatch();
        verifyNoInteractions(mail);
        assertThat(jdbc.queryForObject("select email_status from notification_event where id=?", String.class, id)).isEqualTo("CANCELLED");
    }

    @Test
    void attendanceCommitsWhenNotificationAudienceLookupFails() {
        failAudienceSelectInPostgres();

        var session = attendance.openSession(course.getId(), currentOccurrence(), lecturer.getId());

        assertThat(sessions.findById(session.getSessionId())).isPresent();
        assertAudienceReadFailedWithoutQueuing();
    }

    @Test
    void materialCommitsWhenNotificationAudienceLookupFails() {
        failAudienceSelectInPostgres();

        var material = classService.createMaterial(course.getId(), lecturer.getId(), CreateMaterialRequest.builder()
                .title("Course material").fileUrl("https://example.test/file.pdf").fileType("PDF").build());

        assertThat(materials.findById(material.getId())).isPresent();
        assertAudienceReadFailedWithoutQueuing();
    }

    private void failAudienceSelectInPostgres() {
        // Run a real failing SELECT on the same transaction after the audience savepoint is created.
        doAnswer(ignored -> jdbc.queryForObject("select 1 from unavailable_notification_audience", Integer.class))
                .when(jdbc).update(argThat(NotificationDeliveryPostgresIT::isAudienceInsert), any(Object[].class));
    }

    private void assertAudienceReadFailedWithoutQueuing() {
        verify(jdbc).update(argThat(NotificationDeliveryPostgresIT::isAudienceInsert), any(Object[].class));
        assertThat(jdbc.queryForObject("select count(*) from notification_intent where class_id = ?",
                Integer.class, course.getId())).isZero();
    }

    private static boolean isAudienceInsert(String sql) {
        return sql != null && sql.contains("insert into notification_intent") && sql.contains("from class_members");
    }

    @Test
    void onlyTheCurrentEnrollmentCanProduceOrReadAJoinedNotice() {
        roster.remove(UUID.randomUUID(), course.getId(), student.getId());
        roster.add(UUID.randomUUID(), course.getId(), student.getId(), false);
        intents.dispatch();
        var firstEvent = jdbc.queryForObject("select id from notification_event where recipient = ?",
                UUID.class, student.getEmail());
        var oldMember = members.findByCourseClassIdAndStudentId(course.getId(), student.getId()).orElseThrow();
        notifications.notifyUser(student.getEmail(), course.getId(), "Old enrollment", "",
                Map.of("type", "CLASS_JOINED", "membershipId", oldMember.getId().toString()));

        roster.remove(UUID.randomUUID(), course.getId(), student.getId());
        roster.add(UUID.randomUUID(), course.getId(), student.getId(), false);
        intents.dispatch();

        var currentMember = members.findByCourseClassIdAndStudentId(course.getId(), student.getId()).orElseThrow();
        assertThat(currentMember.getId()).isNotEqualTo(oldMember.getId());
        assertThat(events.listFor(student.getEmail())).extracting(NotificationEventStore.StoredNotification::legacyId)
                .containsExactly("join-" + currentMember.getId());
        assertThat(jdbc.queryForObject("select count(*) from notification_event where recipient = ?",
                Integer.class, student.getEmail())).isEqualTo(2);
        assertThat(events.markRead(firstEvent, student.getEmail(), false)).isFalse();
        assertThat(events.maySendEmail(firstEvent)).isFalse();
    }

    @Test
    void joinedIntentWaitsForAnEnrollmentBeingRemoved() {
        roster.remove(UUID.randomUUID(), course.getId(), student.getId());
        roster.add(UUID.randomUUID(), course.getId(), student.getId(), false);
        UUID id = jdbc.queryForObject("select id from notification_intent where recipient = ?",
                UUID.class, student.getEmail());

        try (var executor = Executors.newSingleThreadExecutor()) {
            transaction.executeWithoutResult(status -> {
                roster.remove(UUID.randomUUID(), course.getId(), student.getId());
                members.flush();
                assertDoesNotThrow(() -> executor.submit(intents::dispatch).get(5, TimeUnit.SECONDS));
                assertThat(jdbc.queryForObject("select count(*) from notification_event where id = ?", Integer.class, id))
                        .isZero();
                assertThat(jdbc.queryForObject("select next_attempt > now() from notification_intent where id = ?",
                        Boolean.class, id)).isTrue();
            });
        }

        jdbc.update("update notification_intent set next_attempt = now() where id = ?", id);
        intents.dispatch();
        assertThat(jdbc.queryForObject("select count(*) from notification_intent where id = ?", Integer.class, id))
                .isZero();
        assertThat(events.listFor(student.getEmail())).isEmpty();
    }

    @Test
    void detailedEmailWaitsForConcurrentWithdrawalBeforeCheckingAccess() {
        notifications.notifyUser(student.getEmail(), course.getId(), "Class message", "Details", Map.of());
        assertDetailedEmailCancelledAfter(() -> roster.remove(UUID.randomUUID(), course.getId(), student.getId()));
    }

    @Test
    void detailedEmailWaitsForConcurrentMaterialDeletionBeforeCheckingSource() {
        var material = materials.save(vn.edu.uit.edulens.entity.Material.builder().courseClass(course)
                .title("Private material").fileUrl("https://example.test/file.pdf").fileType("PDF").build());
        notifications.notifyUser(student.getEmail(), course.getId(), material.getTitle(), "",
                Map.of("type", "MATERIAL", "materialId", material.getId().toString()));
        assertDetailedEmailCancelledAfter(() -> classService.deleteMaterial(course.getId(), material.getId(), lecturer.getId()));
    }

    @Test
    void emailDetailQueryFailureDefersOneMessageAndContinuesDispatch() {
        notifications.notifyUser(student.getEmail(), course.getId(), "First notice", "First body", Map.of());
        notifications.notifyUser(student.getEmail(), course.getId(), "Next notice", "Next body", Map.of());
        intents.dispatch();
        UUID failedId = jdbc.queryForObject("""
                update notification_event set email_status = 'PENDING', next_attempt = now() - interval '1 minute'
                where recipient = ? and title = 'First notice' returning id
                """, UUID.class, student.getEmail());
        UUID nextId = jdbc.queryForObject("""
                update notification_event set email_status = 'PENDING'
                where recipient = ? and title = 'Next notice' returning id
                """, UUID.class, student.getEmail());

        // Fail the detail query inside the real worker transaction. PostgreSQL aborts the statement's transaction scope.
        doAnswer(ignored -> jdbc.queryForObject("select 1 / 0", Integer.class))
                .when(jdbc).queryForObject(argThat(sql -> sql != null && sql.contains("as class_label")),
                        org.mockito.ArgumentMatchers.<RowMapper<NotificationEventStore.EmailDetails>>any(), eq(failedId));
        EmailService mail = mock(EmailService.class);

        detailedWorker(mail).dispatch();

        assertThat(emailStatus(failedId)).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("select attempts from notification_event where id = ?", Integer.class, failedId))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("select next_attempt > now() from notification_event where id = ?",
                Boolean.class, failedId)).isTrue();
        assertThat(emailStatus(nextId)).isEqualTo("SENT");
        verify(mail).sendNotificationEmail(eq(student.getEmail()), eq("Next notice"), anyString());
        verifyNoMoreInteractions(mail);
    }

    @Test
    void detailedEmailHoldsClassAndUserLocksWhileCallingSmtp() throws Exception {
        notifications.notifyUser(student.getEmail(), course.getId(), "Class message", "Details", Map.of());
        UUID id = markEmailPending();
        EmailService mail = mock(EmailService.class);
        try (var executor = Executors.newSingleThreadExecutor()) {
            doAnswer(invocation -> {
                var probes = executor.submit(() -> {
                    assertWriteBlocked("select id from classes where id = ? for update nowait", course.getId());
                    assertWriteBlocked("select id from users where id = ? for update nowait", student.getId());
                });
                assertDoesNotThrow(() -> probes.get(5, TimeUnit.SECONDS));
                return null;
            }).when(mail).sendNotificationEmail(eq(student.getEmail()), eq("Class message"), anyString());

            detailedWorker(mail).dispatch();
        }
        verify(mail).sendNotificationEmail(eq(student.getEmail()), eq("Class message"), anyString());
        assertThat(emailStatus(id)).isEqualTo("SENT");
    }

    private void assertWriteBlocked(String query, UUID id) {
        assertThatThrownBy(() -> jdbc.queryForObject(query, UUID.class, id))
                .isInstanceOfSatisfying(DataAccessException.class,
                        error -> assertThat(error.getMostSpecificCause()).isInstanceOfSatisfying(java.sql.SQLException.class,
                                sql -> assertThat(sql.getSQLState()).isEqualTo("55P03")));
    }

    private void assertDetailedEmailCancelledAfter(Runnable revokeAccess) {
        UUID id = markEmailPending();
        EmailService mail = mock(EmailService.class);
        var worker = detailedWorker(mail);
        try (var executor = Executors.newSingleThreadExecutor()) {
            transaction.executeWithoutResult(status -> {
                revokeAccess.run();
                assertDoesNotThrow(() -> executor.submit(worker::dispatch).get(5, TimeUnit.SECONDS));
                assertThat(emailStatus(id)).isEqualTo("PENDING");
                verifyNoInteractions(mail);
            });
        }

        jdbc.update("update notification_event set next_attempt = now() where id = ?", id);
        worker.dispatch();
        verifyNoInteractions(mail);
        assertThat(emailStatus(id)).isEqualTo("CANCELLED");
    }

    private UUID markEmailPending() {
        intents.dispatch();
        return jdbc.queryForObject("update notification_event set email_status = 'PENDING' where recipient = ? returning id",
                UUID.class, student.getEmail());
    }

    private String emailStatus(UUID id) {
        return jdbc.queryForObject("select email_status from notification_event where id = ?", String.class, id);
    }

    private NotificationOutboxWorker detailedWorker(EmailService mail) {
        var worker = new NotificationOutboxWorker(events, transaction, mail);
        org.springframework.test.util.ReflectionTestUtils.setField(worker, "detailedEmailEnabled", true);
        return worker;
    }

    private Assignment assignment() {
        return assignments.save(Assignment.builder().courseClass(course).title("Final assignment")
                .deadline(Instant.now().plusSeconds(86400 * 7)).build());
    }

    private User addGradingStudent() {
        return transaction.execute(status -> {
            User account = account(Role.ROLE_STUDENT, "major-information-systems");
            members.save(ClassMember.builder().courseClass(course).student(account).build());
            return account;
        });
    }

    private JsonNode gradingRow(Assignment assignment, User graded) throws Exception {
        var response = mvc.perform(get("/api/v1/assignments/{assignmentId}/submissions", assignment.getId())
                        .with(user(new CustomUserDetails(lecturer))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.draftActionsSupported").value(true))
                .andReturn().getResponse();
        for (var row : json.readTree(response.getContentAsByteArray()).path("data").path("submissions")) {
            if (row.path("studentId").asText().equals(graded.getId().toString())) {
                return row;
            }
        }
        throw new AssertionError("Missing grading row for " + graded.getId());
    }

    private Map<String, Object> gradingRequest(Assignment assignment, User graded, String action, double score)
            throws Exception {
        var row = gradingRow(assignment, graded);
        Map<String, Object> request = new HashMap<>(Map.of(
                "action", action, "score", score, "submissionVersion", row.path("submissionVersion").asText()));
        if (action.equals("PUBLISH_ALL")) {
            request.put("draftBatchVersion", row.path("draftBatchVersion").asText());
        } else {
            request.put("draftVersion", row.path("draftVersion").asText());
        }
        return request;
    }

    private ResultActions performGrade(Assignment assignment, User graded, Map<String, Object> request) throws Exception {
        return mvc.perform(put("/api/v1/assignments/{assignmentId}/submissions/{studentId}/grade",
                        assignment.getId(), graded.getId())
                .with(user(new CustomUserDetails(lecturer)))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(request)));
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
