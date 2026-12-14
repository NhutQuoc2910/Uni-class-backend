package vn.edu.uit.edulens.dto.response.admin;

import java.time.Instant;
import java.util.UUID;

public record AdminPublishedGradeItem(UUID assignmentId, String assignmentTitle, UUID studentId, String studentCode,
                                      String fullName, Double score, String feedback, Instant submittedAt) {
}
