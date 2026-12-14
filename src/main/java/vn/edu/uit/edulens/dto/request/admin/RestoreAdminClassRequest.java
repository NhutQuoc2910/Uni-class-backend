package vn.edu.uit.edulens.dto.request.admin;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public record RestoreAdminClassRequest(@NotNull UUID lecturerId) {
    @JsonAnySetter
    public void rejectUnknownField(String name, JsonNode value) {
        throw new IllegalArgumentException("Unexpected class restore field: " + name);
    }
}
