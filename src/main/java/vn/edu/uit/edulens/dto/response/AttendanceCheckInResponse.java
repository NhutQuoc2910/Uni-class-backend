package vn.edu.uit.edulens.dto.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import vn.edu.uit.edulens.entity.AttendanceRecord.Source;

import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AttendanceCheckInResponse {
    private UUID recordId;
    private UUID sessionId;
    private String classCode;
    private String className;
    private String room;
    private String lecturerName;
    private String scannedAt;
    private Source source;
    private String deviceId;
    private String status;
    private Double distanceMeters;
}
