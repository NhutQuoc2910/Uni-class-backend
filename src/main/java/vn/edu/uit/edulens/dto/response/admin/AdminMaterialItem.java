package vn.edu.uit.edulens.dto.response.admin;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.UUID;

public record AdminMaterialItem(
        UUID id,
        UUID classId,
        String classCode,
        String className,
        String semester,
        String lecturerName,
        String title,
        AdminMaterialCategory category,
        String fileType,
        Instant createdAt,
        @JsonInclude(JsonInclude.Include.ALWAYS) String downloadUrl,
        boolean externalLink,
        @JsonInclude(JsonInclude.Include.ALWAYS) String announcementContent
) {
}
