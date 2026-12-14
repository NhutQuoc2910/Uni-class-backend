package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.repository.AdminAuditRepository;

import java.time.Clock;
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
}
