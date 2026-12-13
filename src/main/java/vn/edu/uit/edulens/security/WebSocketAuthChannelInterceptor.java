package vn.edu.uit.edulens.security;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHandler;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ExecutorChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;
import vn.edu.uit.edulens.repository.AttendanceSessionRepository;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@Component
@RequiredArgsConstructor
public class WebSocketAuthChannelInterceptor implements ExecutorChannelInterceptor {

    private static final Pattern ATTENDANCE_LIVE_TOPIC =
            Pattern.compile("^/topic/attendance-sessions/([^/]+)/live$");

    private final JwtTokenProvider jwtTokenProvider;
    private final CustomUserDetailsService customUserDetailsService;
    private final AttendanceSessionRepository attendanceSessionRepository;
    private final ConcurrentHashMap<String, UUID> attendanceSubscribers = new ConcurrentHashMap<>();

    @Override
    public Message<?> beforeHandle(Message<?> message, MessageChannel channel, MessageHandler handler) {
        var headers = message.getHeaders();
        String destination = SimpMessageHeaderAccessor.getDestination(headers);
        if (SimpMessageHeaderAccessor.getMessageType(headers) != SimpMessageType.MESSAGE
                || destination == null || !destination.startsWith("/topic/attendance-sessions/")) {
            return message;
        }

        Matcher matcher = ATTENDANCE_LIVE_TOPIC.matcher(destination);
        String connectionId = SimpMessageHeaderAccessor.getSessionId(headers);
        UUID userId = connectionId == null ? null : attendanceSubscribers.get(connectionId);
        if (userId == null || !matcher.matches()) {
            return null;
        }
        UUID sessionId;
        try {
            sessionId = UUID.fromString(matcher.group(1));
        } catch (IllegalArgumentException ex) {
            return null;
        }
        // The simple broker supplies the receiving session ID, not the receiving principal.
        return attendanceSessionRepository.canReceiveLiveAttendance(sessionId, userId) ? message : null;
    }

    @EventListener
    public void removeAttendanceSubscriber(SessionDisconnectEvent event) {
        attendanceSubscribers.remove(event.getSessionId());
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null) {
            return message;
        }

        if (StompCommand.CONNECT.equals(accessor.getCommand())) {
            String authHeader = accessor.getFirstNativeHeader("Authorization");
            if (!StringUtils.hasText(authHeader)) {
                authHeader = accessor.getFirstNativeHeader("authorization");
            }
            if (!StringUtils.hasText(authHeader)) {
                authHeader = accessor.getPasscode();
            }

            if (!StringUtils.hasText(authHeader)) {
                log.warn("WebSocket CONNECT rejected: missing Authorization header");
                throw new AccessDeniedException("WebSocket CONNECT requires Authorization header");
            }

            String token = authHeader.startsWith("Bearer ") ? authHeader.substring(7).trim() : authHeader.trim();
            try {
                if (!jwtTokenProvider.validateToken(token)) {
                    log.warn("WebSocket CONNECT rejected: invalid or expired JWT token");
                    throw new AccessDeniedException("Invalid or expired WebSocket JWT token");
                }

                UUID userId = jwtTokenProvider.getUserIdFromToken(token);
                UserDetails userDetails = customUserDetailsService.loadUserById(userId);
                if (userDetails == null || !userDetails.isEnabled()) {
                    log.warn("WebSocket CONNECT rejected: user account disabled or not found");
                    throw new AccessDeniedException("User account is disabled or unauthorized");
                }

                UsernamePasswordAuthenticationToken authentication =
                        new UsernamePasswordAuthenticationToken(userDetails, null, userDetails.getAuthorities());

                if (accessor.isMutable()) {
                    accessor.setUser(authentication);
                } else {
                    StompHeaderAccessor mutableAccessor = StompHeaderAccessor.create(accessor.getCommand());
                    mutableAccessor.copyHeaders(accessor.toMap());
                    mutableAccessor.setUser(authentication);
                    message = org.springframework.messaging.support.MessageBuilder.createMessage(message.getPayload(), mutableAccessor.getMessageHeaders());
                }
                log.info("WebSocket connection authenticated for user: {}", userDetails.getUsername());
            } catch (AccessDeniedException ade) {
                throw ade;
            } catch (Exception ex) {
                log.error("WebSocket authentication error: {}", ex.getMessage());
                throw new AccessDeniedException("WebSocket authentication failed: " + ex.getMessage());
            }
        } else if (StompCommand.SUBSCRIBE.equals(accessor.getCommand())) {
            authorizeSubscribe(accessor);
        } else if (StompCommand.SEND.equals(accessor.getCommand())) {
            authorizeClientSend(accessor);
        }

        return message;
    }

    private void authorizeSubscribe(StompHeaderAccessor accessor) {
        if (!(accessor.getUser() instanceof Authentication authentication)) {
            log.warn("WebSocket SUBSCRIBE rejected: unauthenticated subscription to destination {}", accessor.getDestination());
            throw new AccessDeniedException("Authentication required to subscribe to destination: " + accessor.getDestination());
        }
        String destination = accessor.getDestination();
        if (!StringUtils.hasText(destination)
                || destination.contains("*")
                || destination.contains("?")
                || destination.contains("{")
                || destination.contains("}")) {
            log.warn("WebSocket SUBSCRIBE rejected: wildcard or empty destination {}", destination);
            throw new AccessDeniedException("Wildcard or invalid subscription destination is not permitted");
        }
        if ("/user/queue/notifications".equals(destination)) {
            return;
        }
        if (destination.startsWith("/user/") || destination.startsWith("/queue/")) {
            throw new AccessDeniedException("Subscription to this user/broker destination is not permitted");
        }
        if (destination.startsWith("/topic/")) {
            Matcher matcher = ATTENDANCE_LIVE_TOPIC.matcher(destination);
            if (!matcher.matches()) {
                log.warn("WebSocket SUBSCRIBE rejected: unsupported topic destination {}", destination);
                throw new AccessDeniedException("Subscription to topic is not permitted: " + destination);
            }
            UUID sessionId;
            try {
                sessionId = UUID.fromString(matcher.group(1));
            } catch (IllegalArgumentException ex) {
                throw new AccessDeniedException("Invalid attendance session identifier");
            }
            if (!(authentication.getPrincipal() instanceof CustomUserDetails userDetails)) {
                throw new AccessDeniedException("Authenticated user principal required");
            }
            boolean isAdmin = hasAuthority(authentication, "ROLE_ADMIN");
            boolean isOwningLecturer = hasAuthority(authentication, "ROLE_LECTURER")
                    && attendanceSessionRepository.existsByIdAndCourseClassLecturerId(sessionId, userDetails.getId());
            if (!isAdmin && !isOwningLecturer) {
                log.warn("WebSocket SUBSCRIBE rejected: user {} does not own session {}", userDetails.getId(), sessionId);
                throw new AccessDeniedException("Not authorized to subscribe to attendance session: " + sessionId);
            }
            if (accessor.getSessionId() != null) {
                attendanceSubscribers.put(accessor.getSessionId(), userDetails.getId());
            }
        }
    }

    private void authorizeClientSend(StompHeaderAccessor accessor) {
        if (!(accessor.getUser() instanceof Authentication)) {
            throw new AccessDeniedException("Authentication required for WebSocket SEND");
        }
        String destination = accessor.getDestination();
        if (!StringUtils.hasText(destination)
                || !destination.startsWith("/app/")
                || destination.startsWith("/topic/")
                || destination.startsWith("/queue/")
                || destination.startsWith("/user/")
                || destination.contains("*") || destination.contains("?")) {
            log.warn("WebSocket SEND rejected: client cannot publish to {}", destination);
            throw new AccessDeniedException("Client may only send to application destinations");
        }
    }

    private boolean hasAuthority(Authentication authentication, String authority) {
        return authentication.getAuthorities() != null
                && authentication.getAuthorities().stream()
                .anyMatch(granted -> authority.equals(granted.getAuthority()));
    }
}
