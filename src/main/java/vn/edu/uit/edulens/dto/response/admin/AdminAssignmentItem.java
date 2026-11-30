package vn.edu.uit.edulens.dto.response.admin;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.UUID;

public record AdminAssignmentItem(
        UUID id,
        UUID classId,
        String classCode,
        String className,
        String semester,
        String lecturerName,
        String title,
        Instant deadline,
        Instant createdAt,
        AdminAssignmentStatus status,
        boolean hasAttachment,
        long expectedCount,
        long enrolledSubmittedCount,
        long onTimeSubmittedCount,
        long lateSubmittedCount,
        @JsonInclude(JsonInclude.Include.ALWAYS) Double submissionRate,
        long actualSubmissionCount,
        long gradedFileSubmissionCount,
        long ungradedSubmissionCount,
        long directGradedCount,
        @JsonInclude(JsonInclude.Include.ALWAYS) Double gradingRate,
        @JsonInclude(JsonInclude.Include.ALWAYS) Double averageScore
) {
}
