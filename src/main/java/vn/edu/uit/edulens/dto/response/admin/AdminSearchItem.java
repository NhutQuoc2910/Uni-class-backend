package vn.edu.uit.edulens.dto.response.admin;

import java.util.UUID;

public record AdminSearchItem(Type type, UUID id, String title, String subtitle) {
    public enum Type { USER, CLASS, ASSIGNMENT, MATERIAL, ANNOUNCEMENT, SESSION }
}
