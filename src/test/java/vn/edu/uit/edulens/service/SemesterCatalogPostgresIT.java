package vn.edu.uit.edulens.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.dto.request.admin.AdminSemesterRequest;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.Semester;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.entity.enums.SemesterStatus;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.SemesterRepository;
import vn.edu.uit.edulens.repository.UserRepository;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import static vn.edu.uit.edulens.AdminPrincipalFixture.adminPrincipal;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"spring.jpa.hibernate.ddl-auto=validate", "app.demo.seed-enabled=false"})
@AutoConfigureMockMvc
@Transactional
class SemesterCatalogPostgresIT {
    private static final Instant NOW = Instant.parse("2032-12-07T17:00:00Z");
    private static final Instant OPEN = NOW.minusSeconds(3600);
    private static final Instant CLOSE = NOW.plusSeconds(3600);
    private static final Instant ARCHIVE = NOW.plusSeconds(7200);
    private static final LocalDate TODAY = LocalDate.of(2032, 12, 8);

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        AdminAcademicsAndExportPostgresIT.useDisposableDatabase(registry);
    }

    @Autowired SemesterService service;
    @Autowired SemesterRepository semesters;
    @Autowired CourseClassRepository classes;
    @Autowired UserRepository users;
    @Autowired MockMvc mvc;
    @MockBean Clock clock;

    @BeforeEach
    void setTime() {
        when(clock.instant()).thenReturn(NOW);
    }

    @Test
    void defaultPicksCurrentBeforeNearestUpcomingAtVietnamMidnight() {
        var upcoming = service.create(UUID.randomUUID(), input("Next", TODAY.plusDays(1), ARCHIVE));
        var current = service.create(UUID.randomUUID(), input("Current", TODAY, ARCHIVE));
        var legacy = semesters.saveAndFlush(Semester.builder().name("Unconfigured").status(SemesterStatus.ACTIVE).build());

        assertThat(service.listAdmin(null, true)).extracting(view -> view.id())
                .contains(current.id(), upcoming.id()).doesNotContain(legacy.getId());
        assertThat(service.listAdmin(null, true).stream().filter(view -> view.defaultSelected()).map(view -> view.id()))
                .containsExactly(current.id());
        assertThat(service.listForUser()).anySatisfy(view -> {
            assertThat(view.id()).isEqualTo(legacy.getId());
            assertThat(view.startDate()).isNull();
        });
    }

    @Test
    void normalizationAndDuplicateRejectionShareTheDatabaseKey() {
        assertThat(service.create(UUID.randomUUID(), input("  HKXX(2032-2033)\t", TODAY, ARCHIVE)).name()).isEqualTo("HKXX 2032-2033");
        assertThatThrownBy(() -> service.create(UUID.randomUUID(), input("hkxx 2032-2033", TODAY, ARCHIVE)))
                .isInstanceOfSatisfying(AppException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.SEMESTER_ALREADY_EXISTS));
    }

    @Test
    void legacyConfirmationRequiresFutureArchive() {
        var legacy = semesters.saveAndFlush(Semester.builder().name("Legacy").status(SemesterStatus.ACTIVE).build());
        var request = new AdminSemesterRequest("Legacy", TODAY.minusDays(1), TODAY, OPEN.minusSeconds(3600), OPEN, NOW);
        assertThatThrownBy(() -> service.update(UUID.randomUUID(), legacy.getId(), request))
                .isInstanceOfSatisfying(AppException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
    }

    @Test
    void renameSyncsEveryClassLabelWhileKeepingTheSemesterId() {
        var semester = createSemester("Before rename");
        var active = course(semester, "RENAME-A", ClassStatus.ACTIVE, null, null);
        var archived = course(semester, "RENAME-B", ClassStatus.ARCHIVED, null, null);
        var updated = service.update(UUID.randomUUID(), semester.getId(), input("After rename", TODAY, ARCHIVE));

        assertThat(updated.id()).isEqualTo(semester.getId());
        assertThat(updated.classCount()).isEqualTo(2);
        assertThat(updated.activeClassCount()).isEqualTo(1);
        assertThat(classes.findAllById(java.util.List.of(active.getId(), archived.getId())))
                .extracting(CourseClass::getSemester).containsExactly("After rename", "After rename");
    }

    @Test
    void shorterArchiveRejectsConflictingClassWindow() {
        var semester = createSemester("Semester with own window");
        course(semester, "WINDOW", ClassStatus.ACTIVE, CLOSE, ARCHIVE);
        assertThatThrownBy(() -> service.update(UUID.randomUUID(), semester.getId(), input(semester.getName(), TODAY, ARCHIVE.minusSeconds(1))))
                .isInstanceOfSatisfying(AppException.class, error -> {
                    assertThat(error.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT);
                    assertThat(error.getMessage()).contains("WINDOW");
                });
    }

    @Test
    void deletesBothEmptyAndUsedSemesters() throws Exception {
        var empty = createSemester("Empty");
        var used = createSemester("Used");
        var active = course(used, "STILL-USED", ClassStatus.ACTIVE, null, null);
        var archived = course(used, "ARCHIVED", ClassStatus.ARCHIVED, null, null);
        mvc.perform(delete("/api/v1/admin/semesters/{id}", empty.getId()).with(adminPrincipal()))
                .andExpect(status().isOk());
        assertThat(semesters.existsById(empty.getId())).isFalse();
        mvc.perform(delete("/api/v1/admin/semesters/{id}", used.getId()).with(adminPrincipal()))
                .andExpect(status().isOk());
        classes.flush();
        assertThat(classes.existsByAcademicSemesterId(used.getId())).isFalse();
        assertThat(semesters.existsById(used.getId())).isFalse();
    }

    private Semester createSemester(String name) {
        var response = service.create(UUID.randomUUID(), input(name, TODAY, ARCHIVE));
        return semesters.findById(response.id()).orElseThrow();
    }

    private AdminSemesterRequest input(String name, LocalDate start, Instant archiveAt) {
        return new AdminSemesterRequest(name, start, start.plusDays(30), OPEN, CLOSE, archiveAt);
    }

    private CourseClass course(Semester semester, String code, ClassStatus status, Instant open, Instant close) {
        User lecturer = users.findByEmail("semester-catalog-lecturer@example.test").orElseGet(() ->
                users.saveAndFlush(User.builder().email("semester-catalog-lecturer@example.test")
                        .passwordHash("fixture").fullName("Test lecturer").role(Role.ROLE_LECTURER)
                        .lecturerId("GV3203999").academicIssueYear(2032).academicUnitKey("faculty-information-systems").build()));
        return classes.saveAndFlush(CourseClass.builder().academicSemester(semester).semester(semester.getName())
                .lecturer(lecturer).name(code).code(code).inviteCode(code).status(status)
                .enrollmentOpenAt(open).enrollmentCloseAt(close).build());
    }
}
