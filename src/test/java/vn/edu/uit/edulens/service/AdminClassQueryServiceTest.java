package vn.edu.uit.edulens.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AdminClassQueryServiceTest {

    @Test
    void absenceWarningUsesExactUnroundedThreshold() {
        assertThat(vn.edu.uit.edulens.dto.response.AttendanceSummaryResponse.of(0, 0, 0, 0, 0, 0, 0).exceedsAbsenceThreshold()).isFalse();
        assertThat(vn.edu.uit.edulens.dto.response.AttendanceSummaryResponse.of(0, 0, 0, 0, 0, 1, 5).exceedsAbsenceThreshold()).isFalse();
        assertThat(vn.edu.uit.edulens.dto.response.AttendanceSummaryResponse.of(0, 0, 0, 0, 0, 20, 100).exceedsAbsenceThreshold()).isFalse();
        assertThat(vn.edu.uit.edulens.dto.response.AttendanceSummaryResponse.of(0, 0, 0, 0, 0, 2000, 10000).exceedsAbsenceThreshold()).isFalse();
        assertThat(vn.edu.uit.edulens.dto.response.AttendanceSummaryResponse.of(0, 0, 0, 0, 0, 2001, 10000).exceedsAbsenceThreshold()).isTrue();
        assertThat(AdminClassQueryService.roundOneDecimal(2001, 10000)).isEqualTo(20.0);
    }

    @Test
    void normalizeCodeReturnsTrimmedStudentIdOrNull() {
        assertThat(AdminClassQueryService.normalizeCode(null)).isNull();
        assertThat(AdminClassQueryService.normalizeCode("   ")).isNull();
        assertThat(AdminClassQueryService.normalizeCode(" 24520001 ")).isEqualTo("24520001");
    }
}
