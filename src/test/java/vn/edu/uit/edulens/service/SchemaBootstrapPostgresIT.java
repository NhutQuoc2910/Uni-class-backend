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
        String url = System.getenv("ADMIN_TEST_DB_URL");
        if (url == null || !url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/uniclass_admin_test")) {
            throw new IllegalStateException("Use the disposable localhost database uniclass_admin_test");
        }
        try (Connection connection = DriverManager.getConnection(
                url, System.getenv("ADMIN_TEST_DB_USERNAME"), System.getenv("ADMIN_TEST_DB_PASSWORD"))) {
            connection.setAutoCommit(false);
            try {
                UUID lecturer = UUID.randomUUID();
                UUID course = UUID.randomUUID();
                UUID material = UUID.randomUUID();
                String content = "Thông báo lịch học. ".repeat(20);
                insertAnnouncement(connection, lecturer, course, material, content);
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

    private void insertAnnouncement(Connection connection, UUID lecturer, UUID course, UUID material, String content)
            throws SQLException {
        try (var statement = connection.prepareStatement("""
                INSERT INTO users (id, email, full_name, password_hash, role, status,
                                   otp_failed_attempts, created_at, updated_at)
                VALUES (?, ?, 'Test lecturer', 'unused', 'ROLE_LECTURER', 'ACTIVE', 0, now(), now())
                """)) {
            statement.setObject(1, lecturer);
            statement.setString(2, lecturer + "@example.invalid");
            statement.executeUpdate();
        }
        try (var statement = connection.prepareStatement("""
                INSERT INTO classes (id, lecturer_id, code, name, semester, invite_code, status, created_at)
                VALUES (?, ?, 'TEST', 'Test class', 'Test semester', ?, 'ACTIVE', now())
                """)) {
            statement.setObject(1, course);
            statement.setObject(2, lecturer);
            statement.setString(3, course.toString().substring(0, 12));
            statement.executeUpdate();
        }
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
