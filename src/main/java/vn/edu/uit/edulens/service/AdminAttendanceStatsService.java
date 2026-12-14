package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.dto.response.admin.AdminAttendanceResponse;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.repository.AttendanceSessionRepository;
import vn.edu.uit.edulens.repository.AttendanceSessionRepository.ClosedAttendanceTotals;

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class AdminAttendanceStatsService {

    private final AttendanceSessionRepository sessions;
    private final AttendanceSummaryService attendanceSummary;
    private final Clock clock;

    AttendanceSummaryService.Snapshot loadSummary(List<UUID> classIds, Instant asOf) {
        return attendanceSummary.load(classIds, asOf);
    }

    @Transactional(readOnly = true)
    public Map<UUID, AdminAttendanceResponse> summarize(List<CourseClass> classes) {
        return summarize(classes, loadSummary(classes.stream().map(CourseClass::getId).toList(), clock.instant()));
    }

    Map<UUID, AdminAttendanceResponse> summarize(List<CourseClass> classes, AttendanceSummaryService.Snapshot summary) {
        if (classes.isEmpty()) {
            return Map.of();
        }
        Map<UUID, ClosedAttendanceTotals> totals = sessions
                .summarizeClosedAttendance(classes.stream().map(CourseClass::getId).toList()).stream()
                .collect(Collectors.toMap(ClosedAttendanceTotals::getClassId, Function.identity()));
        Map<UUID, AdminAttendanceResponse> results = new HashMap<>();
        for (CourseClass course : classes) {
            ClosedAttendanceTotals total = totals.get(course.getId());
            long closed = total == null ? 0 : total.getClosedSessionCount();
            long present = total == null ? 0 : total.getPresentCount();
            long expected = total == null ? 0 : total.getExpectedCount();
            Double rate = expected == 0 ? null : Math.round(1000.0 * present / expected) / 10.0;
            results.put(course.getId(), new AdminAttendanceResponse(
                    course.getId(), course.getCode(), course.getName(), closed, present, expected, rate, summary.forClass(course.getId())));
        }
        return results;
    }
}
