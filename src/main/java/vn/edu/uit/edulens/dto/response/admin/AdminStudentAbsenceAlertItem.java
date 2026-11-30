package vn.edu.uit.edulens.dto.response.admin;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.UUID;

public record AdminStudentAbsenceAlertItem(
        UUID studentId,
        String fullName,
        String email,
        @JsonInclude(JsonInclude.Include.ALWAYS) String studentCode,
        UUID classId,
        String classCode,
        String className,
        String semester,
        long presentCount,
        long eligibleSessionCount,
        long absentCount,
        @JsonInclude(JsonInclude.Include.ALWAYS) Double absenceRate
) {
}
