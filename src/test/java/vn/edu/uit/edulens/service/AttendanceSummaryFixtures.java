package vn.edu.uit.edulens.service;

import vn.edu.uit.edulens.repository.AttendanceRecordRepository;
import vn.edu.uit.edulens.repository.AttendanceSessionRepository;
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import vn.edu.uit.edulens.repository.ClassScheduleRepository;
import vn.edu.uit.edulens.repository.ScheduleExceptionRepository;

import static org.mockito.Mockito.mock;

final class AttendanceSummaryFixtures {
    private AttendanceSummaryFixtures() {}

    static AttendanceSummaryService emptyService() {
        return new AttendanceSummaryService(mock(ClassScheduleRepository.class), mock(ScheduleExceptionRepository.class),
                mock(ClassMemberRepository.class), mock(AttendanceSessionRepository.class),
                mock(AttendanceRecordRepository.class));
    }
}
