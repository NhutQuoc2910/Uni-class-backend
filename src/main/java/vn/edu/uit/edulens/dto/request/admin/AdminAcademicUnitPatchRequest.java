package vn.edu.uit.edulens.dto.request.admin;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.Set;

public record AdminAcademicUnitPatchRequest(String name, String facultyName, String educationProgram) {
    private static final Set<String> FIELDS = Set.of("name", "facultyName", "educationProgram");

    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static AdminAcademicUnitPatchRequest fromJson(JsonNode body) {
        if (!body.isObject() || body.isEmpty()) {
            throw new IllegalArgumentException("An academic unit change is required");
        }
        var fields = body.fields();
        while (fields.hasNext()) {
            var field = fields.next();
            if (!FIELDS.contains(field.getKey()) || !field.getValue().isTextual()) {
                throw new IllegalArgumentException("Invalid academic unit field: " + field.getKey());
            }
        }
        return new AdminAcademicUnitPatchRequest(body.path("name").textValue(),
                body.path("facultyName").textValue(), body.path("educationProgram").textValue());
    }
}
