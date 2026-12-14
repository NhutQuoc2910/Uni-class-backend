package vn.edu.uit.edulens.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import vn.edu.uit.edulens.entity.enums.Role;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

@Repository
@RequiredArgsConstructor
public class AcademicUnitRepository {
    private static final String SELECT = """
            SELECT unit_key, role, unit_number, name, faculty_name, education_program, archived_at
            FROM academic_units
            """;
    private static final String ORDER = """
             ORDER BY name COLLATE "vi-x-icu", unit_key COLLATE "C"
            """;
    private static final String FILTER = """
             WHERE (CAST(? AS varchar) IS NULL OR role = ?)
               AND (CAST(? AS boolean) IS NULL OR (archived_at IS NOT NULL) = ?)
            """;
    private static final RowMapper<Unit> ROW = (row, index) -> {
        var archived = row.getObject("archived_at", OffsetDateTime.class);
        return new Unit(row.getString("unit_key"), Role.valueOf(row.getString("role")), row.getInt("unit_number"),
                row.getString("name"), row.getString("faculty_name"), row.getString("education_program"),
                archived == null ? null : archived.toInstant());
    };

    private final JdbcTemplate jdbc;

    public record Unit(String key, Role role, int number, String name, String facultyName, String educationProgram,
                       Instant archivedAt) {
        public String code() {
            return String.format(Locale.ROOT, "%02d", number);
        }
    }

    public List<Unit> findActive(Role role) {
        return jdbc.query(SELECT + "WHERE role = ? AND archived_at IS NULL" + ORDER, ROW, role.name());
    }

    public Optional<Unit> findActive(Role role, String key, boolean lockForIssue) {
        // Issuers can share the unit row, while catalog edits and archival need an exclusive lock.
        String lock = lockForIssue ? " FOR SHARE" : "";
        return jdbc.query(SELECT + "WHERE role = ? AND unit_key = ? AND archived_at IS NULL" + lock,
                ROW, role.name(), key).stream().findFirst();
    }

    public Optional<Unit> findForUpdate(String key) {
        return jdbc.query(SELECT + "WHERE unit_key = ? FOR UPDATE", ROW, key).stream().findFirst();
    }

    public Page<Unit> findPage(Role role, Boolean archived, Pageable page) {
        String roleName = role == null ? null : role.name();
        List<Unit> rows = jdbc.query(SELECT + FILTER + ORDER + "LIMIT ? OFFSET ?", ROW,
                roleName, roleName, archived, archived, page.getPageSize(), page.getOffset());
        long count = jdbc.queryForObject("SELECT count(*) FROM academic_units" + FILTER,
                Long.class, roleName, roleName, archived, archived);
        return new PageImpl<>(rows, page, count);
    }

    public int nextNumber(Role role) {
        // A new unit has no row to lock. Keep allocations for the two catalogs independent.
        int catalog = role == Role.ROLE_STUDENT ? 1 : 2;
        jdbc.queryForObject("SELECT 1 FROM pg_advisory_xact_lock(64172, ?)", Integer.class, catalog);
        return jdbc.queryForObject("SELECT coalesce(max(unit_number), 0) + 1 FROM academic_units WHERE role = ?",
                Integer.class, role.name());
    }

    public void insert(Unit unit) {
        jdbc.update("""
                INSERT INTO academic_units (unit_key, role, unit_number, name, faculty_name, education_program)
                VALUES (?, ?, ?, ?, ?, ?)
                """, unit.key(), unit.role().name(), unit.number(), unit.name(), unit.facultyName(),
                unit.educationProgram());
    }

    public void updateMetadata(Unit unit) {
        jdbc.update("""
                UPDATE academic_units SET name = ?, faculty_name = ?, education_program = ? WHERE unit_key = ?
                """, unit.name(), unit.facultyName(), unit.educationProgram(), unit.key());
    }

    public void updateArchivedAt(String key, Instant archivedAt) {
        jdbc.update("UPDATE academic_units SET archived_at = ? WHERE unit_key = ?",
                archivedAt == null ? null : OffsetDateTime.ofInstant(archivedAt, ZoneOffset.UTC), key);
    }
}
