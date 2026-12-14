package vn.edu.uit.edulens.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.config.DemoDataSeeder;
import vn.edu.uit.edulens.entity.enums.VisibilityOverride;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.UserRepository;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
        "spring.jpa.hibernate.ddl-auto=validate",

        "app.demo.seed-enabled=false",
        "app.demo.require-configured-passwords=true",
        "app.demo.admin-password=TestOnlyAdmin@2026",
        "app.demo.account-password=TestOnlyStudent@2026"
})
@Transactional
class DemoSeedPostgresIT {
    @Autowired private DemoDataSeeder seeder;
    @Autowired private UserRepository users;
    @Autowired private CourseClassRepository classes;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private JdbcTemplate jdbc;

    @DynamicPropertySource
    static void useDisposableDatabase(DynamicPropertyRegistry registry) {
        String url = System.getenv("ADMIN_TEST_DB_URL");
        if (url == null || !url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/uniclass_admin_test")) {
            throw new IllegalStateException("Use the disposable localhost database uniclass_admin_test");
        }
        registry.add("app.lifecycle.scheduler-enabled", () -> false);
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", () -> System.getenv("ADMIN_TEST_DB_USERNAME"));
        registry.add("spring.datasource.password", () -> System.getenv("ADMIN_TEST_DB_PASSWORD"));
    }

    @Test
    void usesConfiguredDemoPasswordWhenSeedingAndKeepsExistingDemoClasses() {
        seeder.setSeedEnabled(true);
        try {
            seeder.seed();
            var lecturer = users.findByEmail("lecturer@uit.edu.vn").orElseThrow();
            assertThat(passwordEncoder.matches("TestOnlyStudent@2026", lecturer.getPasswordHash())).isTrue();
            var originalClasses = classes.findByLecturerId(lecturer.getId());
            assertThat(originalClasses).isNotEmpty().allSatisfy(course -> {
                assertThat(course.getAcademicSemester().getId()).isNotNull();
                assertThat(course.getSemester()).isEqualTo(course.getAcademicSemester().getName());
                assertThat(course.getVisibilityOverride()).isEqualTo(VisibilityOverride.FORCE_PRIVATE);
            });
            var semesterId = originalClasses.getFirst().getAcademicSemester().getId();

            seeder.seed();

            assertThat(classes.findByLecturerId(lecturer.getId())).hasSameElementsAs(originalClasses)
                    .allSatisfy(course -> assertThat(course.getAcademicSemester().getId()).isEqualTo(semesterId));
        } finally {
            seeder.setSeedEnabled(false);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"major-information-systems", "faculty-information-systems"})
    void skipsDemoSeedWhenARequiredUnitIsArchived(String archivedKey) {
        jdbc.update("UPDATE academic_units SET archived_at = now() WHERE unit_key = ?", archivedKey);
        seeder.setSeedEnabled(true);
        try {
            seeder.seed();
            assertThat(users.findByEmail("lecturer@uit.edu.vn")).isEmpty();
            assertThat(users.findByEmail("student1@uit.edu.vn")).isEmpty();
        } finally {
            seeder.setSeedEnabled(false);
        }
    }
}
