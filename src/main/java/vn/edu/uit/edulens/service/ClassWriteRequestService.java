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
public class ClassWriteRequestService {
    public static final String REQUEST_HEADER = "Idempotency-Key";

    public enum Outcome { APPLIED, CANCELLED }

    private final JdbcTemplate jdbc;

    @Transactional
    public <T> T apply(UUID actorId, UUID requestId, Supplier<T> write) {
        // The claim becomes visible only if the class mutation commits with it.
        if (!recordOutcome(actorId, requestId, Outcome.APPLIED)) {
            throw new AppException(ErrorCode.CLASS_WRITE_REQUEST_SETTLED);
        }
        return write.get();
    }

    @Transactional
    public Outcome cancelOrRead(UUID actorId, UUID requestId) {
        // The unique key waits for an in-flight write before choosing the outcome.
        if (recordOutcome(actorId, requestId, Outcome.CANCELLED)) {
            return Outcome.CANCELLED;
        }
        String outcome = jdbc.queryForObject("""
                SELECT outcome FROM class_write_requests WHERE actor_id = ? AND request_id = ?
                """, String.class, actorId, requestId);
        return Outcome.valueOf(outcome);
    }

    private boolean recordOutcome(UUID actorId, UUID requestId, Outcome outcome) {
        return jdbc.update("""
                INSERT INTO class_write_requests (actor_id, request_id, outcome)
                VALUES (?, ?, ?) ON CONFLICT (actor_id, request_id) DO NOTHING
                """, actorId, requestId, outcome.name()) == 1;
    }
}
