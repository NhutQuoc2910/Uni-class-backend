package vn.edu.uit.edulens.dto.request.admin;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import vn.edu.uit.edulens.entity.enums.Role;

public record AdminAcademicUnitCreateRequest(@NotNull Role role, @NotBlank String name,
                                            String facultyName, String educationProgram) {
    @JsonAnySetter
    public void rejectUnknownField(String name, JsonNode value) {
        throw new IllegalArgumentException("Unexpected academic unit field: " + name);
    }
}
