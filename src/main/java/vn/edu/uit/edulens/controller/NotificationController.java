package vn.edu.uit.edulens.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.uit.edulens.dto.response.ApiResponse;
import vn.edu.uit.edulens.dto.response.NotificationItemResponse;
import vn.edu.uit.edulens.repository.NotificationEventStore;
import vn.edu.uit.edulens.repository.NotificationEventStore.StoredNotification;
import vn.edu.uit.edulens.security.CustomUserDetails;
import vn.edu.uit.edulens.service.ClassService;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

import static java.util.stream.Collectors.toMap;

@Tag(name = "5. Notifications", description = "Các API danh sách thông báo của người dùng")
@RestController
@RequestMapping("/api/v1/notifications")
@RequiredArgsConstructor
@Slf4j
public class NotificationController {
    private final ClassService classService;
    private final NotificationEventStore events;

    @Operation(summary = "Lấy danh sách thông báo tổng hợp từ các lớp đang tham gia")
    @GetMapping
    public ApiResponse<List<NotificationItemResponse>> getNotifications(
            @AuthenticationPrincipal CustomUserDetails userDetails
    ) {
        if (userDetails == null) return ApiResponse.success(List.of());

        var current = classService.getNotifications(userDetails.getId(), userDetails.getUser().getRole());
        Map<String, NotificationItemResponse> byId = current.stream().collect(toMap(
                NotificationItemResponse::getId, Function.identity(), (first, duplicate) -> first));
        var matched = new HashSet<String>();
        var result = new ArrayList<NotificationItemResponse>();
        for (var stored : listSaved(userDetails.getUser().getEmail())) {
            String legacyId = stored.legacyId();
            var saved = stored.item();
            boolean grade = "GRADE".equals(saved.getCategory());
            boolean transientEvent = legacyId != null && (legacyId.startsWith("att-") || legacyId.startsWith("urgent-"));
            if (grade || transientEvent) {
                var live = byId.get(legacyId);
                if (live == null || (grade && !"GRADE".equals(live.getCategory())) || !matched.add(legacyId)) continue;
                result.add(new NotificationItemResponse(saved.getId(), live.getTitle(), live.getBody(),
                        live.getCourseCode(), grade ? saved.getCreatedAt() : live.getCreatedAt(), live.getCategory(),
                        saved.isUnread() && live.isUnread()));
            } else {
                if (legacyId != null) matched.add(legacyId);
                result.add(saved);
            }
        }
        current.stream().filter(item -> !matched.contains(item.getId())).forEach(result::add);
        result.sort(Comparator.comparing(NotificationController::createdAt,
                Comparator.nullsFirst(Comparator.naturalOrder())).reversed());
        return ApiResponse.success(result);
    }

    private static Instant createdAt(NotificationItemResponse item) {
        String timestamp = item.getCreatedAt();
        return timestamp == null || timestamp.isBlank() ? null : Instant.parse(timestamp);
    }

    private List<StoredNotification> listSaved(String recipient) {
        try {
            return events.listFor(recipient);
        } catch (DataAccessException error) {
            log.warn("Could not read saved notifications; returning current class activity: {}",
                    error.getClass().getSimpleName());
            return List.of();
        }
    }

    @PatchMapping("/{id}/read")
    public ResponseEntity<ApiResponse<Boolean>> markRead(
            @AuthenticationPrincipal CustomUserDetails userDetails, @PathVariable String id,
            @RequestParam(defaultValue = "false") boolean unread
    ) {
        if (userDetails == null || !id.startsWith("evt-")) return ResponseEntity.badRequest().build();
        UUID notificationId;
        try {
            notificationId = UUID.fromString(id.substring(4));
        } catch (IllegalArgumentException error) {
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.ok(ApiResponse.success(
                events.markRead(notificationId, userDetails.getUser().getEmail(), unread)));
    }
}
