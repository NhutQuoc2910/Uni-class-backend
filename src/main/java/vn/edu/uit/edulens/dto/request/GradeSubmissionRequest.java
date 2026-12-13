package vn.edu.uit.edulens.dto.request;

import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class GradeSubmissionRequest {
    @NotNull(message = "Điểm số không được để trống")
    private Double score;

    private String feedback;

    private Boolean publishAll;

    // SAVE_DRAFT, PUBLISH_ONE or PUBLISH_ALL. Null always publishes one (legacy clients).
    private String action;
    private String submissionVersion;
    private String draftVersion;
    private String draftBatchVersion;

    public GradeSubmissionRequest(Double score, String feedback, Boolean publishAll) {
        this.score = score; this.feedback = feedback; this.publishAll = publishAll;
    }
}
