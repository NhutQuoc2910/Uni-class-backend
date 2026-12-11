package vn.edu.uit.edulens.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import vn.edu.uit.edulens.entity.AttendanceRecord;
import vn.edu.uit.edulens.entity.AttendanceSession;
import vn.edu.uit.edulens.entity.ClassMember;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.repository.AttendanceRecordRepository;
import vn.edu.uit.edulens.repository.AttendanceSessionRepository;
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import vn.edu.uit.edulens.repository.CourseClassRepository;

import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AttendanceRosterTest {
    @Mock AttendanceSessionRepository sessions;
    @Mock AttendanceRecordRepository records;
    @Mock ClassMemberRepository members;
    @Mock CourseClassRepository classes;
    @Mock vn.edu.uit.edulens.repository.UserRepository users;
    @Mock ScheduleService schedules;
    @InjectMocks AttendanceService attendance;

    @Test
    void unopenedRecordsStayPendingDuringSessionAndRosterContainsEveryStudent() {
        CourseClass course = CourseClass.builder().id(UUID.randomUUID()).build();
        AttendanceSession session = AttendanceSession.builder().id(UUID.randomUUID()).courseClass(course).build();
        var roster = IntStream.range(0, 100)
                .mapToObj(index -> ClassMember.builder().student(User.builder().id(UUID.randomUUID())
                        .fullName("Sinh viên " + index).build()).build())
                .toList();
        var present = AttendanceRecord.builder().student(roster.getFirst().getStudent()).build();
        lenient().when(members.findWithStudentByCourseClassId(course.getId())).thenReturn(roster);
        lenient().when(records.findBySessionId(session.getId())).thenReturn(List.of(present));
        lenient().when(records.findWithStudentBySessionId(session.getId())).thenReturn(List.of(present));

        var response = attendance.toLiveSessionResponse(session);

        assertThat(response.getAttendees()).hasSize(100);
        assertThat(response.getPresentCount()).isEqualTo(1);
        assertThat(response.getAbsentCount()).isZero();
        assertThat(response.getAttendees()).filteredOn(item -> item.getStatus().equals("PENDING")).hasSize(99);
    }
}
