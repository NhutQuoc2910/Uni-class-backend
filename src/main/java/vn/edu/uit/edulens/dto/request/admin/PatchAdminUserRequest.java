package vn.edu.uit.edulens.dto.request.admin;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

public record PatchAdminUserRequest(Map<String, String> fields) {
    private static final Set<String> ALLOWED = Set.of("fullName", "phone", "academicDegree", "academicRank", "position");

    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static PatchAdminUserRequest fromJson(JsonNode body) {
        if (!body.isObject() || body.isEmpty()) {
            throw new IllegalArgumentException("A profile change is required");
        }
        var values = new LinkedHashMap<String, String>();
        var fields = body.fields();
        while (fields.hasNext()) {
            var field = fields.next();
            JsonNode value = field.getValue();
            if (!ALLOWED.contains(field.getKey()) || (!value.isTextual() && !value.isNull())) {
                throw new IllegalArgumentException("Invalid account field: " + field.getKey());
            }
            values.put(field.getKey(), value.textValue());
        }
        return new PatchAdminUserRequest(Collections.unmodifiableMap(values));
    }
}
