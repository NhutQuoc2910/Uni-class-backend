package vn.edu.uit.edulens.service;

import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SchemaBootstrapPostgresIT {
    @Test
    void applicationRoleCanStoreLongAnnouncementsButCannotChangeSchema() throws SQLException {
        try (Connection connection = testConnection()) {
            connection.setAutoCommit(false);
            try {
                UUID lecturer = UUID.randomUUID();
                UUID course = UUID.randomUUID();
                UUID material = UUID.randomUUID();
                String content = "Thông báo lịch học. ".repeat(20);
                insertCourse(connection, lecturer, course);
                insertAnnouncement(connection, course, material, content);
                try (var statement = connection.prepareStatement("SELECT file_url FROM materials WHERE id = ?")) {
                    statement.setObject(1, material);
                    try (var result = statement.executeQuery()) {
                        assertThat(result.next()).isTrue();
                        assertThat(result.getString(1)).isEqualTo(content);
                    }
                }
                try (var statement = connection.createStatement()) {
                    assertThatThrownBy(() -> statement.execute("CREATE TABLE schema_privilege_probe (id int)"))
                            .isInstanceOfSatisfying(SQLException.class,
                                    error -> assertThat(error.getSQLState()).isEqualTo("42501"));
                }
            } finally {
                connection.rollback();
            }
        }
    }

    @Test
    void cutoverAllowsClosedQrHistoryButRejectsOpeningQrSessions() throws SQLException {
        try (Connection connection = testConnection()) {
            connection.setAutoCommit(false);
            try {
                UUID course = UUID.randomUUID();
                insertCourse(connection, UUID.randomUUID(), course);
                try (var statement = connection.prepareStatement("""
                        INSERT INTO attendance_sessions (id, class_id, status, created_at, closed_at)
                        VALUES (gen_random_uuid(), ?, 'CLOSED', now(), now())
                        """)) {
                    statement.setObject(1, course);
                    assertThat(statement.executeUpdate()).isEqualTo(1);
                }
                try (var statement = connection.prepareStatement("""
                        INSERT INTO attendance_sessions (id, class_id, status, created_at)
                        VALUES (gen_random_uuid(), ?, 'OPEN', now())
                        """)) {
                    statement.setObject(1, course);
                    assertThatThrownBy(statement::executeUpdate).isInstanceOfSatisfying(SQLException.class, error -> {
                        assertThat(error.getSQLState()).isEqualTo("23514");
                        assertThat(error.getMessage()).contains("attendance_sessions_open_requires_occurrence");
                    });
                }
            } finally {
                connection.rollback();
            }
        }
    }

    @Test
    void classRequiresAnExistingSemesterAndRuntimeCanMaintainCatalogRows() throws SQLException {
        try (Connection connection = testConnection()) {
            connection.setAutoCommit(false);
            try {
                UUID course = UUID.randomUUID();
                insertCourse(connection, UUID.randomUUID(), course);
                try (var statement = connection.prepareStatement("""
                        UPDATE semesters SET updated_at = now() WHERE id = (SELECT semester_id FROM classes WHERE id = ?)
                        """)) {
                    statement.setObject(1, course);
                    assertThat(statement.executeUpdate()).isEqualTo(1);
                }
                try (var statement = connection.prepareStatement("UPDATE classes SET semester_id = ? WHERE id = ?")) {
                    statement.setObject(1, UUID.randomUUID());
                    statement.setObject(2, course);
                    assertThatThrownBy(statement::executeUpdate).isInstanceOfSatisfying(SQLException.class,
                            error -> assertThat(error.getSQLState()).isEqualTo("23503"));
                }
            } finally {
                connection.rollback();
            }
        }
    }

    @Test
    void adminBusinessColumnsAndAuditGrantsAreAvailable() throws SQLException {
        try (Connection connection = testConnection()) {
            connection.setAutoCommit(false);
            try {
                UUID lecturer = UUID.randomUUID();
                insertCourse(connection, lecturer, UUID.randomUUID());
                try (var statement = connection.prepareStatement("SELECT archived_at FROM users WHERE id = ?")) {
                    statement.setObject(1, lecturer);
                    try (var rows = statement.executeQuery()) {
                        assertThat(rows.next()).isTrue();
                        assertThat(rows.getObject(1)).isNull();
                    }
                }
                try (var statement = connection.createStatement()) {
                    assertThat(statement.executeUpdate("""
                            UPDATE academic_units SET archived_at = now() WHERE unit_key = 'major-information-systems'
                            """)).isOne();
                    assertThat(statement.executeUpdate("""
                            INSERT INTO academic_units (unit_key, role, unit_number, name)
                            VALUES ('schema-probe-faculty', 'ROLE_LECTURER', 98, 'Schema probe')
                            """)).isOne();
                }
                try (var insert = connection.prepareStatement("""
                        INSERT INTO admin_audit_events (id, actor_id, target_id, resource_type, action, occurred_at, changed_fields)
                        VALUES (gen_random_uuid(), ?, 'schema-probe-faculty', 'ACADEMIC_UNIT', 'CREATE', now(), ARRAY['name'])
                        """)) {
                    insert.setObject(1, lecturer);
                    assertThat(insert.executeUpdate()).isOne();
                }
                try (var statement = connection.createStatement();
                     var rows = statement.executeQuery("""
                             SELECT has_table_privilege(current_user, 'admin_audit_events', 'UPDATE'),
                                    has_table_privilege(current_user, 'admin_audit_events', 'DELETE'),
                                    has_table_privilege(current_user, 'academic_units', 'DELETE'),
                                    has_schema_privilege(current_user, 'public', 'CREATE'),
                                    EXISTS (SELECT 1 FROM admin_audit_events WHERE target_id = 'schema-probe-faculty')
                             """)) {
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getBoolean(1)).isFalse();
                    assertThat(rows.getBoolean(2)).isFalse();
                    assertThat(rows.getBoolean(3)).isFalse();
                    assertThat(rows.getBoolean(4)).isFalse();
                    assertThat(rows.getBoolean(5)).isTrue();
                }
                try (var statement = connection.prepareStatement("UPDATE users SET archived_at = now() WHERE id = ?")) {
                    statement.setObject(1, lecturer);
                    assertThatThrownBy(statement::executeUpdate).isInstanceOfSatisfying(SQLException.class, error -> {
                        assertThat(error.getSQLState()).isEqualTo("23514");
                        assertThat(error.getMessage()).contains("users_archived_must_be_locked");
                    });
                }
            } finally {
                connection.rollback();
            }
        }
    }

    @Test
    void applicationCanWriteAllSupportedAccountOtpPurposes() throws SQLException {
        try (Connection connection = testConnection()) {
            connection.setAutoCommit(false);
            try {
                UUID account = UUID.randomUUID();
                insertCourse(connection, account, UUID.randomUUID());
                try (var statement = connection.prepareStatement("UPDATE users SET otp_purpose = ? WHERE id = ?")) {
                    statement.setObject(2, account);
                    for (String purpose : new String[]{"REGISTER", "FORGOT_PASSWORD", "CHANGE_PASSWORD"}) {
                        statement.setString(1, purpose);
                        assertThat(statement.executeUpdate()).isEqualTo(1);
                    }
                    statement.setString(1, "OTHER_PURPOSE");
                    assertThatThrownBy(statement::executeUpdate).isInstanceOfSatisfying(SQLException.class, error -> {
                        assertThat(error.getSQLState()).isEqualTo("23514");
                        assertThat(error.getMessage()).contains("users_otp_purpose_check");
                    });
                }
            } finally {
                connection.rollback();
            }
        }
    }

    private Connection testConnection() throws SQLException {
        String url = System.getenv("ADMIN_TEST_DB_URL");
        if (url == null || !url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/uniclass_admin_test")) {
            throw new IllegalStateException("Use the disposable localhost database uniclass_admin_test");
        }
        return DriverManager.getConnection(
                url, System.getenv("ADMIN_TEST_DB_USERNAME"), System.getenv("ADMIN_TEST_DB_PASSWORD"));
    }

    private void insertCourse(Connection connection, UUID lecturer, UUID course) throws SQLException {
        try (var statement = connection.prepareStatement("""
                INSERT INTO users (id, email, full_name, password_hash, role, status,
                                   otp_failed_attempts, created_at, updated_at, lecturer_id, academic_issue_year, academic_unit_key)
                VALUES (?, ?, 'Test lecturer', 'unused', 'ROLE_LECTURER', 'ACTIVE', 0, now(), now(), 'GV9203001', 2092, 'faculty-information-systems')
                """)) {
            statement.setObject(1, lecturer);
            statement.setString(2, lecturer + "@example.invalid");
            statement.executeUpdate();
        }
        UUID semester = UUID.randomUUID();
        String semesterName = "Semester " + semester;
        try (var statement = connection.prepareStatement("""
                INSERT INTO semesters (id, name, status, created_at, updated_at)
                VALUES (?, ?, 'ACTIVE', now(), now())
                """)) {
            statement.setObject(1, semester);
            statement.setString(2, semesterName);
            assertThat(statement.executeUpdate()).isEqualTo(1);
        }
        try (var statement = connection.prepareStatement("""
                INSERT INTO classes (id, lecturer_id, code, name, semester, semester_id, invite_code, status, created_at)
                VALUES (?, ?, 'TEST', 'Test class', ?, ?, ?, 'ACTIVE', now())
                """)) {
            statement.setObject(1, course);
            statement.setObject(2, lecturer);
            statement.setString(3, semesterName);
            statement.setObject(4, semester);
            statement.setString(5, course.toString().substring(0, 12));
            statement.executeUpdate();
        }
    }

    private void insertAnnouncement(Connection connection, UUID course, UUID material, String content) throws SQLException {
        try (var statement = connection.prepareStatement("""
                INSERT INTO materials (id, class_id, title, file_type, file_url, created_at)
                VALUES (?, ?, 'Test notice', 'ANNOUNCEMENT', ?, now())
                """)) {
            statement.setObject(1, material);
            statement.setObject(2, course);
            statement.setString(3, content);
            statement.executeUpdate();
        }
    }
}
