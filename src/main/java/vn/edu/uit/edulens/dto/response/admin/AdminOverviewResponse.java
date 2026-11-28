package vn.edu.uit.edulens.dto.response.admin;

public record AdminOverviewResponse(
        long userCount,
        long classCount,
        long assignmentCount,
        long submissionCount
) {
}
