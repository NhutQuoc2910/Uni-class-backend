package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.dto.response.admin.AdminAuditEventResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminPageResponse;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.AdminAuditRepository;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AdminAuditService {
    private final AdminAuditRepository events;
    private final Clock clock;

    static void addChangedField(List<String> fields, String name, Object before, Object after) {
        if (!Objects.equals(before, after)) {
            fields.add(name);
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(UUID actorId, String resourceType, String targetId, String action, List<String> changedFields) {
        events.insert(actorId, resourceType, targetId, action, clock.instant(), changedFields);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AdminPageResponse<AdminAuditEventResponse> list(Instant from, Instant to, String resourceType,
                                                           String action, UUID actorId, int page, int size) {
        if (from != null && to != null && !from.isBefore(to)) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Thời điểm kết thúc phải sau thời điểm bắt đầu");
        }
        return AdminPageResponse.from(events.findPage(from, to, filter(resourceType), filter(action), actorId,
                AdminQuery.page(page, size, "occurredAt")));
    }

    private static String filter(String value) {
        if (value == null || value.isBlank()) return null;
        if (value.length() > 50) throw new AppException(ErrorCode.INVALID_INPUT, "Bộ lọc nhật ký không hợp lệ");
        return value.strip();
    }
}
