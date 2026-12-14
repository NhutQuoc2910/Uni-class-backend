package vn.edu.uit.edulens.entity.enums;

import vn.edu.uit.edulens.entity.User;

public enum AdminUserLifecycleStatus {
    ACTIVE, LOCKED, ARCHIVED;

    public static AdminUserLifecycleStatus from(User user) {
        if (user.getArchivedAt() != null) {
            return ARCHIVED;
        }
        return user.getStatus() == UserStatus.ACTIVE ? ACTIVE : LOCKED;
    }
}
