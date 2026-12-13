package vn.edu.uit.edulens.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

import java.util.Locale;

public record AddClassStudentRequest(
        @NotBlank(message = "Vui lòng nhập mã số sinh viên")
        @Pattern(regexp = "SV[0-9]{7}", message = "Mã số sinh viên phải gồm SV và 7 chữ số")
        String studentCode
) {
    public AddClassStudentRequest {
        if (studentCode != null) {
            studentCode = studentCode.strip().toUpperCase(Locale.ROOT);
        }
    }
}
