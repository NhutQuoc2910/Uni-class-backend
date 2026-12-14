package vn.edu.uit.edulens.dto.response.admin;

import com.fasterxml.jackson.annotation.JsonInclude;
import vn.edu.uit.edulens.dto.response.AttendanceSummaryResponse;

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
        boolean absenceWarning,
        AttendanceSummaryResponse attendanceSummary
) {
    public AdminClassMemberItem(
        UUID studentId,
        String fullName,
        String email,
        String studentCode,
        Instant joinedAt,
        long presentCount,
        long eligibleSessionCount,
        Double absenceRate,
        boolean absenceWarning
    ) {
        this(studentId, fullName, email, studentCode, joinedAt, presentCount, eligibleSessionCount, absenceRate,
                absenceWarning, AttendanceSummaryResponse.EMPTY);
    }
}
