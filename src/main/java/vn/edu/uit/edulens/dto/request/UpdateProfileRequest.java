package vn.edu.uit.edulens.dto.request;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.*;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@JsonIgnoreProperties({"studentId", "lecturerId", "cohort"})
public class UpdateProfileRequest {
    private String fullName;
    private String phone;
    private String avatarUrl;
    private String fcmToken;
    private String faculty;
    private String educationProgram;
    private String academicDegree;
    private String academicRank;
    private String position;
}
