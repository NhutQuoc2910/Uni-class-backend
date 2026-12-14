package vn.edu.uit.edulens.dto.response.admin;

import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.repository.AcademicUnitRepository.Unit;

public record AdminAcademicUnitResponse(String key, Role role, String code, String name, String facultyName,
                                         String educationProgram, LifecycleStatus lifecycleStatus) {
    public enum LifecycleStatus { ACTIVE, ARCHIVED }

    public static AdminAcademicUnitResponse from(Unit unit) {
        return new AdminAcademicUnitResponse(unit.key(), unit.role(), unit.code(), unit.name(), unit.facultyName(),
                unit.educationProgram(), unit.archivedAt() == null ? LifecycleStatus.ACTIVE : LifecycleStatus.ARCHIVED);
    }
}
