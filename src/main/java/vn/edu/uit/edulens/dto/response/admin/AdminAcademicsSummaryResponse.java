package vn.edu.uit.edulens.dto.response.admin;

import com.fasterxml.jackson.annotation.JsonInclude;

public record AdminAcademicsSummaryResponse(
        long assignmentCount,
        long openAssignmentCount,
        long overdueAssignmentCount,
        long expectedSubmissionCount,
        long enrolledSubmittedCount,
        long onTimeSubmittedCount,
        long lateSubmittedCount,
        @JsonInclude(JsonInclude.Include.ALWAYS) Double submissionRate,
        long actualSubmissionCount,
        long gradedFileSubmissionCount,
        long ungradedSubmissionCount,
        long directGradedCount,
        @JsonInclude(JsonInclude.Include.ALWAYS) Double gradingRate,
        long materialCount,
        long fileMaterialCount,
        long announcementCount,
        long urgentAnnouncementCount
) {
}
