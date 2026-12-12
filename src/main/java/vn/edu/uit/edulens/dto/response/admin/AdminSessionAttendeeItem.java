package vn.edu.uit.edulens.dto.response.admin;

import com.fasterxml.jackson.annotation.JsonInclude;

import vn.edu.uit.edulens.entity.AttendanceRecord.Source;

import java.time.Instant;
import java.util.UUID;

public record AdminSessionAttendeeItem(
        UUID studentId,
        String fullName,
        String email,
        @JsonInclude(JsonInclude.Include.ALWAYS) String studentCode,
        @JsonInclude(JsonInclude.Include.ALWAYS) Instant joinedAt,
        String status,
        Source source,
        @JsonInclude(JsonInclude.Include.ALWAYS) Instant scannedAt,
        @JsonInclude(JsonInclude.Include.ALWAYS) String deviceId,
        @JsonInclude(JsonInclude.Include.ALWAYS) String verifiedBssid,
        @JsonInclude(JsonInclude.Include.ALWAYS) Double distanceMeters
) {
}
