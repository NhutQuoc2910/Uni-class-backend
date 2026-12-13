package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;

import java.util.UUID;
import java.util.function.Supplier;

@Service
@RequiredArgsConstructor
public class AdminClassWriteRequestService {
    public static final String REQUEST_HEADER = "Idempotency-Key";

    public enum Outcome { APPLIED, CANCELLED }

    private final JdbcTemplate jdbc;

    @Transactional
    public <T> T apply(UUID adminId, UUID requestId, Supplier<T> write) {
        // The claim becomes visible only if the class mutation commits with it.
        if (!recordOutcome(adminId, requestId, Outcome.APPLIED)) {
            throw new AppException(ErrorCode.CLASS_WRITE_REQUEST_SETTLED);
        }
        return write.get();
    }

    @Transactional
    public Outcome cancelOrRead(UUID adminId, UUID requestId) {
        // The unique key waits for an in-flight write before choosing the outcome.
        if (recordOutcome(adminId, requestId, Outcome.CANCELLED)) {
            return Outcome.CANCELLED;
        }
        String outcome = jdbc.queryForObject("""
                SELECT outcome FROM admin_class_write_requests WHERE admin_id = ? AND request_id = ?
                """, String.class, adminId, requestId);
        return Outcome.valueOf(outcome);
    }

    private boolean recordOutcome(UUID adminId, UUID requestId, Outcome outcome) {
        return jdbc.update("""
                INSERT INTO admin_class_write_requests (admin_id, request_id, outcome)
                VALUES (?, ?, ?) ON CONFLICT (admin_id, request_id) DO NOTHING
                """, adminId, requestId, outcome.name()) == 1;
    }
}
