package vn.edu.uit.edulens.dto.request.admin;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import vn.edu.uit.edulens.entity.enums.Role;

import java.util.Locale;

public record CreateAdminUserRequest(
        @NotBlank @Email @Size(max = 255) String email,
        @NotBlank @Size(max = 255) String fullName,
        String phone,
        @NotNull Role role,
        @NotBlank @Size(max = 80) String academicUnitKey,
        @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) @NotBlank @Size(min = 6, max = 72) String password
) {
    public CreateAdminUserRequest {
        email = email == null ? null : email.strip().toLowerCase(Locale.ROOT);
        fullName = fullName == null ? null : fullName.strip();
        academicUnitKey = academicUnitKey == null ? null : academicUnitKey.strip();
    }

    @JsonAnySetter
    public void rejectUnknownField(String name, JsonNode value) {
        throw new IllegalArgumentException("Unexpected account field: " + name);
    }

    @Override
    public String toString() {
        return "CreateAdminUserRequest[role=" + role + "]";
    }
}
