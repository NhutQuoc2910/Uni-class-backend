package vn.edu.uit.edulens.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.uit.edulens.dto.response.ApiResponse;
import vn.edu.uit.edulens.dto.response.NotificationItemResponse;
import vn.edu.uit.edulens.security.CustomUserDetails;
import vn.edu.uit.edulens.service.ClassService;

import java.util.Collections;
import java.util.List;

@Tag(name = "5. Notifications", description = "Các API danh sách thông báo của người dùng")
@RestController
@RequestMapping("/api/v1/notifications")
@RequiredArgsConstructor
public class NotificationController {

    private final ClassService classService;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    @Operation(summary = "Lấy danh sách thông báo tổng hợp từ các lớp đang tham gia")
    @GetMapping
    public ResponseEntity<ApiResponse<List<NotificationItemResponse>>> getNotifications(
            @AuthenticationPrincipal CustomUserDetails userDetails
    ) {
        if (userDetails == null) {
            return ResponseEntity.ok(ApiResponse.success(Collections.emptyList()));
        }
        List<NotificationItemResponse> notifications = classService.getNotifications(
                userDetails.getId(),
                userDetails.getUser().getRole()
        );
        var email = userDetails.getUser().getEmail();
        var suppressed = new java.util.HashSet<String>();
        var persisted = jdbc.query("select n.*, c.code from notification_event n left join classes c on c.id=n.class_id where n.recipient=? order by n.created_at desc", (rs,i)->{
            String legacy = rs.getString("legacy_id");
            if (legacy != null) { suppressed.add(legacy); }
            return new NotificationItemResponse("evt-"+rs.getString("id"),rs.getString("title"),rs.getString("body"),rs.getString("code"),rs.getTimestamp("created_at").toInstant().toString(),rs.getString("category"),rs.getBoolean("unread"));
        },email);
        for(var item:notifications) if(!suppressed.contains(item.getId())) persisted.add(item);
        persisted.sort(java.util.Comparator.comparing(NotificationItemResponse::getCreatedAt,java.util.Comparator.nullsFirst(java.util.Comparator.naturalOrder())).reversed());
        return ResponseEntity.ok(ApiResponse.success(persisted));
    }
    @org.springframework.web.bind.annotation.PatchMapping("/{id}/read")
    public ResponseEntity<ApiResponse<Boolean>> markRead(@AuthenticationPrincipal CustomUserDetails userDetails, @org.springframework.web.bind.annotation.PathVariable String id, @org.springframework.web.bind.annotation.RequestParam(defaultValue="false") boolean unread) {
        if(userDetails==null || !id.startsWith("evt-")) return ResponseEntity.badRequest().build();
        java.util.UUID uuid;
        try { uuid=java.util.UUID.fromString(id.substring(4)); } catch(IllegalArgumentException e){return ResponseEntity.badRequest().build();}
        int changed=jdbc.update("update notification_event set unread=? where id=? and recipient=?",unread,uuid,userDetails.getUser().getEmail());
        return ResponseEntity.ok(ApiResponse.success(changed>0));
    }
}
