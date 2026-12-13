package vn.edu.uit.edulens.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.uit.edulens.entity.ClassMember;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.NotificationEventStore;
import vn.edu.uit.edulens.repository.UserRepository;
import vn.edu.uit.edulens.security.CustomUserDetails;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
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
    @Autowired private NotificationService notifications;
    @Autowired private NotificationIntentWorker intents;
    @SpyBean private NotificationEventStore events;
    @MockBean(name = "brokerMessagingTemplate") private SimpMessagingTemplate messages;

    private User student;
    private CourseClass course;
    private ClassMember membership;

    @BeforeEach
    void setUp() {
        transaction.executeWithoutResult(status -> {
            var lecturer = account(Role.ROLE_LECTURER, "faculty-information-systems");
            student = account(Role.ROLE_STUDENT, "major-information-systems");
            String code = "N-" + UUID.randomUUID().toString().substring(0, 8);
            course = createCourse(lecturer, code);
            membership = members.save(ClassMember.builder().courseClass(course).student(student).build());
        });
    }

    @Test
    void onlyCurrentMemberCanReadAndMarkClassNotifications() throws Exception {
        notifications.notifyUser(student.getEmail(), course.getId(), "Grade", "Feedback", Map.of("type", "GRADE"));
        intents.dispatch();
        String id = "evt-" + jdbc.queryForObject("select id from notification_event where recipient = ?", UUID.class, student.getEmail());
        mvc.perform(get("/api/v1/notifications").with(user(new CustomUserDetails(student))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].id").value(id));

        notifications.notifyUser(student.getEmail(), course.getId(), "New grade", "Private", Map.of("type", "GRADE"));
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
        notifications.notifyUser(removed.getEmail(), course.getId(), "Grade", "", Map.of("type", "GRADE"));
        intents.dispatch();
        jdbc.update("delete from class_members where class_id = ? and student_id = ?", course.getId(), removed.getId());
        notifications.notifyUser(student.getEmail(), course.getId(), "Grade", "", Map.of("type", "GRADE"));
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
    void liveGradeOnlySignalsAnAuthorizedRestRefresh() throws Exception {
        notifications.notifyUser(student.getEmail(), course.getId(), "Có điểm mới", "Điểm: 9.5 · Nhận xét: Bài tốt",
                Map.of("type", "GRADE", "submissionId", UUID.randomUUID().toString()));
        intents.dispatch();
        verify(messages).convertAndSendToUser(student.getEmail(), "/queue/notifications", Map.of("type", "NOTIFICATIONS_UPDATED"));
        mvc.perform(get("/api/v1/notifications").with(user(new CustomUserDetails(student))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].body").value("Điểm: 9.5 · Nhận xét: Bài tốt"));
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
