package vn.edu.uit.edulens.service;

import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import vn.edu.uit.edulens.dto.request.admin.AdminSemesterRequest;
import vn.edu.uit.edulens.entity.Semester;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.SemesterRepository;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class SemesterServiceTest {
    private final SemesterRepository semesters = mock(SemesterRepository.class);
    private final CourseClassRepository classes = mock(CourseClassRepository.class);
    private final Clock clock = Clock.fixed(ClassEnrollmentPolicyTest.OPEN, ZoneOffset.UTC);
    private final SemesterService service = new SemesterService(semesters, classes, clock, mock(AdminAuditService.class),
            mock(vn.edu.uit.edulens.repository.NotificationEventStore.class));

    @Test
    void mapsDatabaseUniqueViolationToSemesterConflictAfterSuccessfulNamePrecheck() {
        String name = "HK1 2026-2027";
        var request = new AdminSemesterRequest(name, LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 8),
                ClassEnrollmentPolicyTest.OPEN, ClassEnrollmentPolicyTest.CLOSE, ClassEnrollmentPolicyTest.ARCHIVE);
        when(semesters.normalizeName(name)).thenReturn(name);
        when(semesters.findByNormalizedName(name)).thenReturn(Optional.empty());
        var violation = new ConstraintViolationException("duplicate name", new SQLException("duplicate", "23505"),
                "uq_semesters_name_lower");
        when(semesters.saveAndFlush(any(Semester.class))).thenThrow(new DataIntegrityViolationException("conflict", violation));

        assertThatThrownBy(() -> service.create(java.util.UUID.randomUUID(), request)).isInstanceOfSatisfying(AppException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.SEMESTER_ALREADY_EXISTS));
    }

    @Test
    void defaultsToNearestUpcomingSemesterAndUsesIdForATie() {
        Semester later = upcoming("Later", 11, "00000000-0000-0000-0000-000000000001");
        Semester higherId = upcoming("Same day B", 9, "00000000-0000-0000-0000-000000000003");
        Semester lowerId = upcoming("Same day A", 9, "00000000-0000-0000-0000-000000000002");
        when(semesters.findAll()).thenReturn(List.of(higherId, later, lowerId));

        assertThat(service.listAdmin(null, true).stream().filter(view -> view.defaultSelected()).map(view -> view.id()))
                .containsExactly(lowerId.getId());
    }

    private Semester upcoming(String name, int startDay, String id) {
        Semester semester = ClassEnrollmentPolicyTest.configuredSemester();
        semester.setId(UUID.fromString(id));
        semester.setName(name);
        semester.setStartDate(LocalDate.of(2026, 12, startDay));
        semester.setAutoArchiveAt(Instant.parse("2026-12-22T01:00:00Z"));
        return semester;
    }
}
