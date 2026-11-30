package vn.edu.uit.edulens.dto.response.admin;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record AdminAssignmentDetailResponse(
        UUID id,
        UUID classId,
        String classCode,
        String className,
        String semester,
        String lecturerName,
        String title,
        @JsonInclude(JsonInclude.Include.ALWAYS) String description,
        Instant deadline,
        Instant createdAt,
        AdminAssignmentStatus status,
        boolean hasAttachment,
        @JsonInclude(JsonInclude.Include.ALWAYS) String attachmentUrl,
        boolean attachmentExternalLink,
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
        @JsonInclude(JsonInclude.Include.ALWAYS) Double averageScore,
        List<AdminAssignmentSubmissionItem> submissions
) {
}
