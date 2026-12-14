package vn.edu.uit.edulens.dto.response.admin;

import com.fasterxml.jackson.annotation.JsonInclude;
import vn.edu.uit.edulens.dto.response.AttendanceSummaryResponse;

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
        @JsonInclude(JsonInclude.Include.ALWAYS) Double absenceRate,
        AttendanceSummaryResponse attendanceSummary
) {
    public AdminStudentAbsenceAlertItem(
        UUID studentId,
        String fullName,
        String email,
        String studentCode,
        UUID classId,
        String classCode,
        String className,
        String semester,
        long presentCount,
        long eligibleSessionCount,
        long absentCount,
        Double absenceRate
    ) {
        this(studentId, fullName, email, studentCode, classId, classCode, className, semester, presentCount,
                eligibleSessionCount, absentCount, absenceRate, AttendanceSummaryResponse.EMPTY);
    }
}
