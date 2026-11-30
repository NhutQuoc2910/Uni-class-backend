package vn.edu.uit.edulens.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AdminClassQueryServiceTest {

    @Test
    void absenceWarningUsesExactUnroundedThreshold() {
        assertThat(AdminClassQueryService.isAbsenceWarning(0, 0)).isFalse();
        assertThat(AdminClassQueryService.isAbsenceWarning(1, 5)).isFalse();
        assertThat(AdminClassQueryService.isAbsenceWarning(20, 100)).isFalse();
        assertThat(AdminClassQueryService.isAbsenceWarning(2000, 10000)).isFalse();
        assertThat(AdminClassQueryService.isAbsenceWarning(2001, 10000)).isTrue();
        assertThat(AdminClassQueryService.roundOneDecimal(2001, 10000)).isEqualTo(20.0);
    }

    @Test
    void normalizeCodeReturnsTrimmedStudentIdOrNull() {
        assertThat(AdminClassQueryService.normalizeCode(null)).isNull();
        assertThat(AdminClassQueryService.normalizeCode("   ")).isNull();
        assertThat(AdminClassQueryService.normalizeCode(" 24520001 ")).isEqualTo("24520001");
    }
}
