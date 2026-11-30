package vn.edu.uit.edulens.dto.response.admin;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.UUID;

public record AdminAssignmentSubmissionItem(
        @JsonInclude(JsonInclude.Include.ALWAYS) UUID submissionId,
        UUID studentId,
        String fullName,
        String email,
        @JsonInclude(JsonInclude.Include.ALWAYS) String studentCode,
        boolean enrolled,
        AdminSubmissionState submissionState,
        @JsonInclude(JsonInclude.Include.ALWAYS) Instant submittedAt,
        @JsonInclude(JsonInclude.Include.ALWAYS) String fileUrl,
        boolean fileExternalLink,
        @JsonInclude(JsonInclude.Include.ALWAYS) Double score,
        @JsonInclude(JsonInclude.Include.ALWAYS) String feedback
) {
}
