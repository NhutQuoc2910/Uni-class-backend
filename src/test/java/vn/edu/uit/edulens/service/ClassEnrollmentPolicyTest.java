package vn.edu.uit.edulens.service;

import org.junit.jupiter.api.Test;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.Semester;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.entity.enums.SemesterStatus;
import vn.edu.uit.edulens.entity.enums.VisibilityOverride;

import java.time.Instant;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static vn.edu.uit.edulens.entity.enums.EnrollmentVisibility.PRIVATE;
import static vn.edu.uit.edulens.entity.enums.EnrollmentVisibility.PUBLIC;

class ClassEnrollmentPolicyTest {
    static final Instant OPEN = Instant.parse("2026-12-08T01:00:00Z");
    static final Instant CLOSE = Instant.parse("2026-12-08T02:00:00Z");
    static final Instant ARCHIVE = Instant.parse("2026-12-08T04:00:00Z");

    static Semester configuredSemester() {
        return Semester.builder().name("HK1 2026-2027").status(SemesterStatus.ACTIVE)
                .startDate(LocalDate.of(2026, 12, 8)).endDate(LocalDate.of(2026, 12, 20))
                .enrollmentOpenAt(OPEN).enrollmentCloseAt(CLOSE).autoArchiveAt(ARCHIVE).build();
    }

    @Test
    void visibilityUsesInclusiveOpenExclusiveCloseAndArchiveCutoff() {
        CourseClass course = CourseClass.builder().academicSemester(configuredSemester()).build();
        assertThat(ClassEnrollmentPolicy.visibility(course, OPEN.minusNanos(1))).isEqualTo(PRIVATE);
        assertThat(ClassEnrollmentPolicy.visibility(course, OPEN)).isEqualTo(PUBLIC);
        assertThat(ClassEnrollmentPolicy.visibility(course, CLOSE.minusNanos(1))).isEqualTo(PUBLIC);
        assertThat(ClassEnrollmentPolicy.visibility(course, CLOSE)).isEqualTo(PRIVATE);
        course.setVisibilityOverride(VisibilityOverride.FORCE_PUBLIC);
        assertThat(ClassEnrollmentPolicy.visibility(course, ARCHIVE.minusNanos(1))).isEqualTo(PUBLIC);
        assertThat(ClassEnrollmentPolicy.visibility(course, ARCHIVE)).isEqualTo(PRIVATE);
        course.setVisibilityOverride(VisibilityOverride.FORCE_PRIVATE);
        assertThat(ClassEnrollmentPolicy.visibility(course, OPEN)).isEqualTo(PRIVATE);
    }

    @Test
    void missingConfigurationAndStoredArchivedStatesTakePrecedenceOverForcePublic() {
        Semester semester = configuredSemester();
        CourseClass course = CourseClass.builder().academicSemester(semester)
                .visibilityOverride(VisibilityOverride.FORCE_PUBLIC).build();
        semester.setStartDate(null);
        assertThat(ClassEnrollmentPolicy.visibility(course, OPEN)).isEqualTo(PRIVATE);
        assertThat(ClassEnrollmentPolicy.isSelectable(semester, OPEN)).isFalse();
        semester.setStartDate(LocalDate.of(2026, 12, 8));
        semester.setStatus(SemesterStatus.ARCHIVED);
        assertThat(ClassEnrollmentPolicy.visibility(course, OPEN)).isEqualTo(PRIVATE);
        semester.setStatus(SemesterStatus.ACTIVE);
        course.setStatus(ClassStatus.ARCHIVED);
        assertThat(ClassEnrollmentPolicy.visibility(course, OPEN)).isEqualTo(PRIVATE);
    }

    @Test
    void aClassMustProvideBothOverrideDatesAndFinishByArchive() {
        Semester semester = configuredSemester();
        ClassEnrollmentPolicy.validateWindow(semester, null, null);
        ClassEnrollmentPolicy.validateWindow(semester, CLOSE, ARCHIVE);
        assertThatThrownBy(() -> ClassEnrollmentPolicy.validateWindow(semester, OPEN, null))
                .isInstanceOf(vn.edu.uit.edulens.exception.AppException.class);
        assertThatThrownBy(() -> ClassEnrollmentPolicy.validateWindow(semester, OPEN, ARCHIVE.plusSeconds(1)))
                .isInstanceOf(vn.edu.uit.edulens.exception.AppException.class);
    }
}
