package vn.edu.uit.edulens.dto.response;

import java.util.UUID;

public record NotificationTarget(Type type, UUID classId, UUID itemId) {
    public enum Type {
        CLASS, ASSIGNMENT, SUBMISSION, ATTENDANCE, ANNOUNCEMENT, MATERIAL, SCHEDULE
    }
}
