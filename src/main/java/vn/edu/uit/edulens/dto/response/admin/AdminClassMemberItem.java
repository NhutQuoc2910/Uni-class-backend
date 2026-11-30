package vn.edu.uit.edulens.dto.response.admin;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.UUID;

public record AdminClassMemberItem(
        UUID studentId,
        String fullName,
        String email,
        String studentCode,
        Instant joinedAt,
        long presentCount,
        long eligibleSessionCount,
        @JsonInclude(JsonInclude.Include.ALWAYS) Double absenceRate,
        boolean absenceWarning
) {
}
