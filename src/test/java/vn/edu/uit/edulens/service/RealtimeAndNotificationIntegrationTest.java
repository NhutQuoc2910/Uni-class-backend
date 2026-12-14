package vn.edu.uit.edulens.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHandler;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.simp.config.SimpleBrokerRegistration;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;
import org.springframework.web.socket.config.annotation.StompWebSocketEndpointRegistration;
import vn.edu.uit.edulens.config.WebSocketConfig;
import vn.edu.uit.edulens.dto.request.AttendanceCheckInRequest;
import vn.edu.uit.edulens.dto.request.CreateAssignmentRequest;
import vn.edu.uit.edulens.dto.request.CreateMaterialRequest;
import vn.edu.uit.edulens.dto.request.OpenAttendanceSessionRequest;
import vn.edu.uit.edulens.dto.request.AttendanceLocationRequest;
import vn.edu.uit.edulens.dto.response.TodayScheduleItem;
import vn.edu.uit.edulens.entity.ClassMember;
import vn.edu.uit.edulens.dto.response.LiveAttendanceSessionResponse;
import vn.edu.uit.edulens.entity.AttendanceRecord;
import vn.edu.uit.edulens.entity.AttendanceSession;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.Material;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.AttendanceStatus;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.entity.enums.SessionStatus;
import vn.edu.uit.edulens.entity.enums.UserStatus;
import vn.edu.uit.edulens.repository.AttendanceRecordRepository;
import vn.edu.uit.edulens.repository.AttendanceSessionRepository;
import vn.edu.uit.edulens.repository.AssignmentRepository;
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.MaterialRepository;
import vn.edu.uit.edulens.repository.UserRepository;
import vn.edu.uit.edulens.security.CustomUserDetails;
import vn.edu.uit.edulens.security.CustomUserDetailsService;
import vn.edu.uit.edulens.security.JwtTokenProvider;
import vn.edu.uit.edulens.security.WebSocketAuthChannelInterceptor;

import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class RealtimeAndNotificationIntegrationTest {

    @Nested
    @DisplayName("WebSocket Configuration & Channel Interceptor Tests")
    class WebSocketConfigTests {

        @Mock
        private JwtTokenProvider jwtTokenProvider;
        @Mock
        private CustomUserDetailsService userDetailsService;
        @Mock
        private AttendanceSessionRepository attendanceSessionRepository;
        @Mock
        private MessageChannel channel;

        private CustomUserDetails principalFor(Role role, UUID id) {
            return new CustomUserDetails(User.builder()
                    .id(id)
                    .email(role.name().toLowerCase() + "@uniclass.app")
                    .passwordHash("hash")
                    .fullName(role.name())
                    .role(role)
                    .status(UserStatus.ACTIVE)
                    .build());
        }

        private Authentication authFor(CustomUserDetails details) {
            return new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                    details, null, details.getAuthorities());
        }

        @Test
        @DisplayName("WebSocketConfig registers /ws endpoints and message brokers correctly")
        void testWebSocketConfigRegistration() {
            WebSocketAuthChannelInterceptor interceptor =
                    new WebSocketAuthChannelInterceptor(jwtTokenProvider, userDetailsService, attendanceSessionRepository);
            WebSocketConfig config = new WebSocketConfig(interceptor);

            StompEndpointRegistry endpointRegistry = mock(StompEndpointRegistry.class);
            StompWebSocketEndpointRegistration registration = mock(StompWebSocketEndpointRegistration.class);
            when(endpointRegistry.addEndpoint("/ws")).thenReturn(registration);
            when(registration.setAllowedOriginPatterns("*")).thenReturn(registration);

            config.registerStompEndpoints(endpointRegistry);
            verify(endpointRegistry, times(2)).addEndpoint("/ws");

            MessageBrokerRegistry brokerRegistry = mock(MessageBrokerRegistry.class);
            SimpleBrokerRegistration brokerRegistration = mock(SimpleBrokerRegistration.class);
            when(brokerRegistry.enableSimpleBroker("/topic", "/queue")).thenReturn(brokerRegistration);
            when(brokerRegistration.setTaskScheduler(any())).thenReturn(brokerRegistration);
            when(brokerRegistration.setHeartbeatValue(any(long[].class))).thenReturn(brokerRegistration);
            config.configureMessageBroker(brokerRegistry);
            verify(brokerRegistry).enableSimpleBroker("/topic", "/queue");
            verify(brokerRegistry).setApplicationDestinationPrefixes("/app");
            verify(brokerRegistry).setUserDestinationPrefix("/user");

            ChannelRegistration channelRegistration = mock(ChannelRegistration.class);
            config.configureClientInboundChannel(channelRegistration);
            verify(channelRegistration).interceptors(interceptor);

            ChannelRegistration outboundRegistration = mock(ChannelRegistration.class);
            config.configureClientOutboundChannel(outboundRegistration);
            verify(outboundRegistration).interceptors(interceptor);
        }

        @Test
        @DisplayName("WebSocketAuthChannelInterceptor authenticates valid JWT on CONNECT")
        void testInterceptorValidJwt() {
            WebSocketAuthChannelInterceptor authInterceptor =
                    new WebSocketAuthChannelInterceptor(jwtTokenProvider, userDetailsService, attendanceSessionRepository);

            UUID userId = UUID.randomUUID();
            String token = "valid-token-xyz";

            when(jwtTokenProvider.validateToken(token)).thenReturn(true);
            when(jwtTokenProvider.getUserIdFromToken(token)).thenReturn(userId);

            UserDetails userDetails = mock(UserDetails.class);
            when(userDetails.isEnabled()).thenReturn(true);
            when(userDetails.getUsername()).thenReturn("student1@uit.edu.vn");
            doReturn(List.of(new SimpleGrantedAuthority("ROLE_STUDENT"))).when(userDetails).getAuthorities();
            when(userDetailsService.loadUserById(userId)).thenReturn(userDetails);

            StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
            accessor.setLeaveMutable(true);
            accessor.setNativeHeader("Authorization", "Bearer " + token);
            Message<?> message = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());

            Message<?> result = authInterceptor.preSend(message, channel);
            assertNotNull(result);

            StompHeaderAccessor resultAccessor = StompHeaderAccessor.wrap(result);
            Authentication auth = (Authentication) resultAccessor.getUser();
            assertNotNull(auth);
            assertEquals(userDetails, auth.getPrincipal());
        }

        @Test
        @DisplayName("WebSocketAuthChannelInterceptor rejects CONNECT without Authorization header")
        void testInterceptorMissingAuthHeader() {
            WebSocketAuthChannelInterceptor authInterceptor =
                    new WebSocketAuthChannelInterceptor(jwtTokenProvider, userDetailsService, attendanceSessionRepository);

            StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
            Message<?> message = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());

            assertThrows(AccessDeniedException.class, () -> authInterceptor.preSend(message, channel));
        }

        @Test
        @DisplayName("WebSocketAuthChannelInterceptor rejects CONNECT with invalid JWT")
        void testInterceptorInvalidJwt() {
            WebSocketAuthChannelInterceptor authInterceptor =
                    new WebSocketAuthChannelInterceptor(jwtTokenProvider, userDetailsService, attendanceSessionRepository);

            when(jwtTokenProvider.validateToken("bad-token")).thenReturn(false);

            StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
            accessor.setNativeHeader("Authorization", "Bearer bad-token");
            Message<?> message = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());

            assertThrows(AccessDeniedException.class, () -> authInterceptor.preSend(message, channel));
        }

        @Test
        @DisplayName("WebSocketAuthChannelInterceptor rejects unauthenticated SUBSCRIBE")
        void testInterceptorRejectsUnauthenticatedSubscribe() {
            WebSocketAuthChannelInterceptor authInterceptor =
                    new WebSocketAuthChannelInterceptor(jwtTokenProvider, userDetailsService, attendanceSessionRepository);

            StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
            accessor.setDestination("/topic/attendance-sessions/" + UUID.randomUUID() + "/live");
            Message<?> message = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());

            assertThrows(AccessDeniedException.class, () -> authInterceptor.preSend(message, channel));
        }

        @Test
        @DisplayName("WebSocketAuthChannelInterceptor allows owning lecturer and admin SUBSCRIBE, rejects student and non-owner")
        void testInterceptorAllowsAuthenticatedSubscribeByOwnership() {
            WebSocketAuthChannelInterceptor authInterceptor =
                    new WebSocketAuthChannelInterceptor(jwtTokenProvider, userDetailsService, attendanceSessionRepository);

            UUID sessionUuid = UUID.randomUUID();
            UUID ownerLecturerId = UUID.randomUUID();
            UUID otherLecturerId = UUID.randomUUID();
            String topic = "/topic/attendance-sessions/" + sessionUuid + "/live";

            when(attendanceSessionRepository.existsByIdAndCourseClassLecturerId(sessionUuid, ownerLecturerId))
                    .thenReturn(true);
            when(attendanceSessionRepository.existsByIdAndCourseClassLecturerId(sessionUuid, otherLecturerId))
                    .thenReturn(false);

            // Owning lecturer -> allowed
            StompHeaderAccessor ownerSub = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
            ownerSub.setUser(authFor(principalFor(Role.ROLE_LECTURER, ownerLecturerId)));
            ownerSub.setDestination(topic);
            assertNotNull(authInterceptor.preSend(MessageBuilder.createMessage(new byte[0], ownerSub.getMessageHeaders()), channel));

            // Admin -> allowed
            StompHeaderAccessor adminSub = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
            adminSub.setUser(authFor(principalFor(Role.ROLE_ADMIN, UUID.randomUUID())));
            adminSub.setDestination(topic);
            assertNotNull(authInterceptor.preSend(MessageBuilder.createMessage(new byte[0], adminSub.getMessageHeaders()), channel));

            // Non-owner lecturer -> rejected
            StompHeaderAccessor otherSub = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
            otherSub.setUser(authFor(principalFor(Role.ROLE_LECTURER, otherLecturerId)));
            otherSub.setDestination(topic);
            assertThrows(AccessDeniedException.class, () -> authInterceptor.preSend(
                    MessageBuilder.createMessage(new byte[0], otherSub.getMessageHeaders()), channel));

            // Student -> rejected
            StompHeaderAccessor studentSub = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
            studentSub.setUser(authFor(principalFor(Role.ROLE_STUDENT, UUID.randomUUID())));
            studentSub.setDestination(topic);
            assertThrows(AccessDeniedException.class, () -> authInterceptor.preSend(
                    MessageBuilder.createMessage(new byte[0], studentSub.getMessageHeaders()), channel));

            // Invalid UUID -> rejected
            StompHeaderAccessor invalidSub = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
            invalidSub.setUser(authFor(principalFor(Role.ROLE_ADMIN, UUID.randomUUID())));
            invalidSub.setDestination("/topic/attendance-sessions/not-a-uuid/live");
            assertThrows(AccessDeniedException.class, () -> authInterceptor.preSend(
                    MessageBuilder.createMessage(new byte[0], invalidSub.getMessageHeaders()), channel));
        }

        @Test
        void liveAttendanceDeliveryRechecksCurrentAccessForEachConnection() {
            var interceptor = new WebSocketAuthChannelInterceptor(jwtTokenProvider, userDetailsService, attendanceSessionRepository);
            UUID sessionId = UUID.randomUUID();
            UUID lecturer = UUID.randomUUID();
            UUID replacement = UUID.randomUUID();
            UUID administrator = UUID.randomUUID();
            String topic = "/topic/attendance-sessions/" + sessionId + "/live";
            var handler = mock(MessageHandler.class);

            when(attendanceSessionRepository.existsByIdAndCourseClassLecturerId(sessionId, lecturer)).thenReturn(true);
            when(attendanceSessionRepository.canReceiveLiveAttendance(sessionId, lecturer)).thenReturn(true, false);
            when(attendanceSessionRepository.existsByIdAndCourseClassLecturerId(sessionId, replacement)).thenReturn(true);
            when(attendanceSessionRepository.canReceiveLiveAttendance(sessionId, replacement)).thenReturn(true);
            when(attendanceSessionRepository.canReceiveLiveAttendance(sessionId, administrator)).thenReturn(true);
            subscribeForAttendance(interceptor, topic, "lecturer-session", Role.ROLE_LECTURER, lecturer);
            subscribeForAttendance(interceptor, topic, "admin-session", Role.ROLE_ADMIN, administrator);

            Message<?> original = outboundMessage(topic, "lecturer-session");
            assertSame(original, interceptor.beforeHandle(original, channel, handler));
            assertNull(interceptor.beforeHandle(original, channel, handler));

            subscribeForAttendance(interceptor, topic, "replacement-session", Role.ROLE_LECTURER, replacement);
            Message<?> next = outboundMessage(topic, "replacement-session");
            assertSame(next, interceptor.beforeHandle(next, channel, handler));
            Message<byte[]> adminMessage = outboundMessage(topic, "admin-session");
            assertSame(adminMessage, interceptor.beforeHandle(adminMessage, channel, handler));

            interceptor.removeAttendanceSubscriber(new SessionDisconnectEvent(this, adminMessage, "admin-session", CloseStatus.NORMAL));
            assertNull(interceptor.beforeHandle(adminMessage, channel, handler));
            Message<?> notification = outboundMessage("/queue/notifications-user123", "other-session");
            assertSame(notification, interceptor.beforeHandle(notification, channel, handler));
        }

        private void subscribeForAttendance(WebSocketAuthChannelInterceptor interceptor, String topic,
                                            String connectionId, Role role, UUID userId) {
            var headers = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
            headers.setDestination(topic);
            headers.setSessionId(connectionId);
            headers.setUser(authFor(principalFor(role, userId)));
            interceptor.preSend(MessageBuilder.createMessage(new byte[0], headers.getMessageHeaders()), channel);
        }

        private Message<byte[]> outboundMessage(String destination, String connectionId) {
            var headers = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
            headers.setDestination(destination);
            headers.setSessionId(connectionId);
            return MessageBuilder.createMessage(new byte[0], headers.getMessageHeaders());
        }

        @Test
        @DisplayName("WebSocketAuthChannelInterceptor rejects wildcard SUBSCRIBE patterns on /topic")
        void testInterceptorRejectsWildcardSubscribe() {
            WebSocketAuthChannelInterceptor authInterceptor =
                    new WebSocketAuthChannelInterceptor(jwtTokenProvider, userDetailsService, attendanceSessionRepository);

            Authentication auth = authFor(principalFor(Role.ROLE_ADMIN, UUID.randomUUID()));
            for (String wildcard : List.of("/topic/**", "/topic/attendance-sessions/*/live", "/topic/attendance-sessions/**")) {
                StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
                accessor.setUser(auth);
                accessor.setDestination(wildcard);
                Message<?> message = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
                assertThrows(AccessDeniedException.class, () -> authInterceptor.preSend(message, channel));
            }
        }

        @Test
        @DisplayName("WebSocketAuthChannelInterceptor rejects client SEND to /topic destinations")
        void testInterceptorRejectsClientSendToTopic() {
            WebSocketAuthChannelInterceptor authInterceptor =
                    new WebSocketAuthChannelInterceptor(jwtTokenProvider, userDetailsService, attendanceSessionRepository);

            Authentication auth = authFor(principalFor(Role.ROLE_LECTURER, UUID.randomUUID()));
            StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SEND);
            accessor.setUser(auth);
            accessor.setDestination("/topic/attendance-sessions/" + UUID.randomUUID() + "/live");
            Message<?> message = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());

            assertThrows(AccessDeniedException.class, () -> authInterceptor.preSend(message, channel));
        }
    }

    @Nested
    @DisplayName("AttendanceService Realtime STOMP & Push Notification Tests")
    class AttendanceServiceRealtimeTests {

        @Mock
        private AttendanceSessionRepository attendanceSessionRepository;
        @Mock
        private AttendanceRecordRepository attendanceRecordRepository;
        @Mock
        private ClassMemberRepository classMemberRepository;
        @Mock
        private CourseClassRepository courseClassRepository;
        @Mock
        private UserRepository userRepository;
        @Mock
        private ScheduleService scheduleService;

        @Mock
        private SimpMessagingTemplate messagingTemplate;
        @InjectMocks
        private AttendanceService attendanceService;

        private UUID studentId;
        private UUID lecturerId;
        private UUID classId;
        private UUID sessionId;
        private CourseClass courseClass;
        private AttendanceSession session;
        private User student;

        @BeforeEach
        void setUp() {
            studentId = UUID.randomUUID();
            lecturerId = UUID.randomUUID();
            classId = UUID.randomUUID();
            sessionId = UUID.randomUUID();

            student = User.builder()
                    .id(studentId)
                    .fullName("Nguyễn Văn An")
                    .role(Role.ROLE_STUDENT)
                    .build();

            User ownerLecturer = User.builder()
                    .id(lecturerId)
                    .fullName("TS. Khoa")
                    .role(Role.ROLE_LECTURER)
                    .build();

            courseClass = CourseClass.builder()
                    .id(classId)
                    .name("Hệ điều hành")
                    .code("IT007.M11")
                    .lecturer(ownerLecturer)
                    .status(ClassStatus.ACTIVE)
                    .build();

            session = AttendanceSession.builder()
                    .id(sessionId)
                    .courseClass(courseClass)
                    .status(SessionStatus.OPEN)
                    .occurrenceKey("test-occurrence").scheduledEndAt(Instant.now().plusSeconds(60))
                    .latitude(10.8700)
                    .longitude(106.8031)
                    .radiusMeters(50.0)
                    .createdAt(Instant.now())
                    .build();

            org.springframework.test.util.ReflectionTestUtils.setField(attendanceService, "messagingTemplate", messagingTemplate);
        }

        @Test
        @DisplayName("checkIn broadcasts live attendance snapshot via WebSocket")
        void testCheckInBroadcastsLiveSnapshot() {
            AttendanceCheckInRequest request = new AttendanceCheckInRequest(sessionId, "DEVICE-UUID-1234",
                    new AttendanceLocationRequest(10.87, 106.8031, 8.0, false, 0L));
            when(attendanceSessionRepository.findForUpdateById(sessionId)).thenReturn(Optional.of(session));
            when(classMemberRepository.findByCourseClassIdAndStudentId(classId, studentId))
                    .thenReturn(Optional.of(ClassMember.builder().student(student).build()));
            when(attendanceRecordRepository.saveAndFlush(any(AttendanceRecord.class))).thenAnswer(i -> i.getArgument(0));

            attendanceService.checkIn(studentId, request);

            verify(messagingTemplate).convertAndSend(
                    eq("/topic/attendance-sessions/" + sessionId + "/live"),
                    any(LiveAttendanceSessionResponse.class)
            );
        }

        @Test
        @DisplayName("closeSession broadcasts CLOSED status via WebSocket")
        void testCloseSessionBroadcastsClosedStatus() {
            when(attendanceSessionRepository.findClassIdBySessionId(sessionId)).thenReturn(Optional.of(classId));
            when(courseClassRepository.findForUpdateById(classId)).thenReturn(Optional.of(session.getCourseClass()));
            when(attendanceSessionRepository.findForUpdateById(sessionId)).thenReturn(Optional.of(session));
            when(attendanceSessionRepository.saveAndFlush(any(AttendanceSession.class))).thenAnswer(i -> i.getArgument(0));

            LiveAttendanceSessionResponse resp = attendanceService.closeSession(sessionId, lecturerId);

            assertEquals(SessionStatus.CLOSED.name(), resp.getStatus());
            verify(messagingTemplate).convertAndSend(
                    eq("/topic/attendance-sessions/" + sessionId + "/live"),
                    any(LiveAttendanceSessionResponse.class)
            );
        }

        @Test
        @DisplayName("closeSession on already CLOSED session preserves closedAt and skips duplicate STOMP broadcast")
        void testCloseSessionAlreadyClosedPreservesClosedAtAndSkipsBroadcast() {
            Instant originalClosedAt = Instant.parse("2026-11-30T10:00:00Z");
            session.setStatus(SessionStatus.CLOSED);
            session.setClosedAt(originalClosedAt);
            when(attendanceSessionRepository.findClassIdBySessionId(sessionId)).thenReturn(Optional.of(classId));
            when(courseClassRepository.findForUpdateById(classId)).thenReturn(Optional.of(session.getCourseClass()));
            when(attendanceSessionRepository.findForUpdateById(sessionId)).thenReturn(Optional.of(session));

            LiveAttendanceSessionResponse resp = attendanceService.closeSession(sessionId, lecturerId);

            assertEquals(SessionStatus.CLOSED.name(), resp.getStatus());
            assertEquals(originalClosedAt, session.getClosedAt());
            verify(attendanceSessionRepository, never()).saveAndFlush(any());
            verifyNoInteractions(messagingTemplate);
        }

        @Test
        @DisplayName("openSession signals eligible students after commit")
        void testOpenSessionSignalsRefreshAfterCommit() {
            var date = java.time.LocalDate.now(ScheduleService.SCHOOL_ZONE);
            OpenAttendanceSessionRequest request = new OpenAttendanceSessionRequest("test-occurrence",
                    new AttendanceLocationRequest(10.87, 106.8031, 8.0, false, 0L));
            when(courseClassRepository.findForUpdateById(classId)).thenReturn(Optional.of(courseClass));
            when(scheduleService.occurrencesOn(List.of(classId), date)).thenReturn(List.of(
                    TodayScheduleItem.builder().date(date).occurrenceKey("test-occurrence")
                            .startTime(java.time.LocalTime.MIN).endTime(java.time.LocalTime.MAX).build()));
            when(attendanceSessionRepository.saveAndFlush(any(AttendanceSession.class))).thenAnswer(i -> {
                AttendanceSession saved = i.getArgument(0);
                saved.setId(sessionId);
                return saved;
            });

            when(classMemberRepository.findStudentEmailsByCourseClassId(classId))
                    .thenReturn(List.of("student@uit.edu.vn"));

            TransactionSynchronizationManager.initSynchronization();
            try {
                attendanceService.openSession(classId, request, lecturerId);
                verifyNoInteractions(messagingTemplate);
                TransactionSynchronizationUtils.triggerAfterCommit();
                verify(messagingTemplate).convertAndSendToUser("student@uit.edu.vn", "/queue/notifications",
                        Map.of("type", "NOTIFICATIONS_UPDATED"));
            } finally {
                TransactionSynchronizationManager.clearSynchronization();
            }
        }
    }

    @Nested
    @DisplayName("Class & Assignment Self-hosted Notification Triggers")
    class DomainPushNotificationTests {

        @Mock
        private CourseClassRepository courseClassRepository;
        @Mock
        private MaterialRepository materialRepository;
        @Mock
        private AssignmentRepository assignmentRepository;
        @Mock
        private NotificationService notificationService;

        @Mock
        private ClassAccessService classAccess;

        @InjectMocks
        private ClassService classService;

        @InjectMocks
        private AssignmentService assignmentService;

        private UUID classId;
        private CourseClass courseClass;

        @BeforeEach
        void setUp() {
            classId = UUID.randomUUID();
            courseClass = CourseClass.builder()
                    .id(classId)
                    .name("Kiến trúc máy tính")
                    .code("CE119.M11")
                    .status(ClassStatus.ACTIVE)
                    .build();

            classService.setNotificationService(notificationService);
            assignmentService.setNotificationService(notificationService);
        }

        @Test
        @DisplayName("createMaterial with urgent announcement notifies class students")
        void testCreateMaterialUrgentNotification() {
            CreateMaterialRequest request = CreateMaterialRequest.builder()
                    .title("Thay đổi phòng thi cuối kỳ")
                    .fileUrl("https://example.com/notice.pdf")
                    .urgentAnnouncement(true)
                    .build();

            when(courseClassRepository.findForUpdateById(classId)).thenReturn(Optional.of(courseClass));
            when(materialRepository.save(any(Material.class))).thenAnswer(i -> i.getArgument(0));

            classService.createMaterial(classId, UUID.randomUUID(), request);

            verify(notificationService).notifyClassStudents(
                    eq(classId),
                    eq("Thông báo khẩn: Thay đổi phòng thi cuối kỳ"),
                    eq("https://example.com/notice.pdf"),
                    argThat(data -> "URGENT_ANNOUNCEMENT".equals(data.get("type"))
                            && classId.toString().equals(data.get("classId"))
                            && "https://example.com/notice.pdf".equals(data.get("content")))
            );
        }

        @Test
        @DisplayName("createAssignment with notifyStudents flag notifies class students")
        void testCreateAssignmentNotification() {
            CreateAssignmentRequest request = CreateAssignmentRequest.builder()
                    .title("Bài tập lớn Kiến trúc máy tính")
                    .deadline("2026-11-20T23:59:59Z")
                    .notifyStudents(true)
                    .build();

            when(courseClassRepository.findForUpdateById(classId)).thenReturn(Optional.of(courseClass));
            when(assignmentRepository.save(any())).thenAnswer(i -> i.getArgument(0));

            assignmentService.createAssignment(classId, UUID.randomUUID(), request);

            verify(notificationService).notifyClassStudents(
                    eq(classId),
                    contains("Bài tập mới"),
                    eq("Hạn nộp: 21/11/2026 · 06:59"),
                    argThat(data -> "NEW_ASSIGNMENT".equals(data.get("type")) && classId.toString().equals(data.get("classId")))
            );
        }
    }

}
