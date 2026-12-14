package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import vn.edu.uit.edulens.dto.response.AttendanceSummaryResponse;
import vn.edu.uit.edulens.dto.response.TodayScheduleItem;
import vn.edu.uit.edulens.entity.ClassMember;
import vn.edu.uit.edulens.entity.enums.AttendanceStatus;
import vn.edu.uit.edulens.entity.enums.ScheduleExceptionStatus;
import vn.edu.uit.edulens.entity.enums.SessionStatus;
import vn.edu.uit.edulens.repository.AttendanceRecordRepository;
import vn.edu.uit.edulens.repository.AttendanceSessionRepository;
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import vn.edu.uit.edulens.repository.ClassScheduleRepository;
import vn.edu.uit.edulens.repository.ScheduleExceptionRepository;

import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static vn.edu.uit.edulens.dto.response.AttendanceSummaryResponse.EMPTY;
import static vn.edu.uit.edulens.service.ClassAttendanceSchedule.completed;

@Service
@RequiredArgsConstructor
public class AttendanceSummaryService {
    private final ClassScheduleRepository schedules;
    private final ScheduleExceptionRepository exceptions;
    private final ClassMemberRepository members;
    private final AttendanceSessionRepository sessions;
    private final AttendanceRecordRepository records;

    Snapshot load(List<UUID> classIds, Instant asOf) {
        if (classIds.isEmpty()) return new Snapshot(Map.of());
        var byClass = schedules.findByCourseClassIdIn(classIds).stream()
                .collect(Collectors.groupingBy(s -> s.getCourseClass().getId()));
        var changesByClass = exceptions.findByCourseClassIdInAndStatusOrderByOriginalDateDesc(
                        classIds, ScheduleExceptionStatus.PUBLISHED).stream()
                .collect(Collectors.groupingBy(e -> e.getCourseClass().getId()));
        var rosterByClass = members.findWithStudentByCourseClassIdIn(classIds).stream()
                .collect(Collectors.groupingBy(m -> m.getCourseClass().getId()));
        Map<UUID, ClassResults> results = new HashMap<>();
        for (UUID classId : classIds) {
            var schedule = new ClassAttendanceSchedule(byClass.getOrDefault(classId, List.of()),
                    changesByClass.getOrDefault(classId, List.of()));
            results.put(classId, new ClassResults(schedule, rosterByClass.getOrDefault(classId, List.of()), asOf));
        }

        Map<UUID, ResolvedSession> resolved = new HashMap<>();
        for (var session : sessions.findByCourseClassIdInAndStatus(classIds, SessionStatus.CLOSED)) {
            var course = results.get(session.getCourseClass().getId());
            course.closed++;
            boolean keyed = session.getOccurrenceKey() != null;
            var lesson = keyed ? course.schedule.resolve(session.getOccurrenceKey())
                    : course.schedule.resolveLegacy(session.getCreatedAt());
            if (lesson != null) {
                resolved.put(session.getId(), new ResolvedSession(course, lesson, keyed));
                course.closedByDate.merge(lesson.getDate(), 1L, Long::sum);
            }
        }
        for (var record : records.findClosedMarksByClassIds(classIds)) {
            var session = resolved.get(record.getSessionId());
            if (session == null) continue;
            var studentMarks = session.course.marks.get(record.getStudentId());
            if (studentMarks == null) continue;
            var mark = new Mark(session.lesson, session.keyed, record.getStatus());
            studentMarks.merge(session.lesson.getOccurrenceKey(), mark, Mark::preferredTo);
        }
        return new Snapshot(results);
    }

    record Snapshot(Map<UUID, ClassResults> courses) {
        AttendanceSummaryResponse forClass(UUID classId) {
            return forStudent(classId, null);
        }

        AttendanceSummaryResponse forStudent(UUID classId, UUID studentId) {
            var course = courses.get(classId);
            return course == null ? EMPTY : course.summary(studentId);
        }

        AttendanceSummaryResponse total(UUID studentId) {
            return courses.values().stream().map(course -> course.summary(studentId))
                    .reduce(EMPTY, AttendanceSummaryResponse::plus);
        }

        AttendanceSummaryResponse on(LocalDate day) {
            return courses.values().stream().map(course -> course.on(day)).reduce(EMPTY, AttendanceSummaryResponse::plus);
        }
    }

    static final class ClassResults {
        private final ClassAttendanceSchedule schedule;
        private final List<ClassMember> roster;
        private final Instant asOf;
        private final long planned;
        private final long held;
        private final Map<UUID, Map<String, Mark>> marks = new HashMap<>();
        private final Map<LocalDate, Long> closedByDate = new HashMap<>();
        private long closed;

        private ClassResults(ClassAttendanceSchedule schedule, List<ClassMember> roster, Instant asOf) {
            this.schedule = schedule;
            this.roster = roster;
            this.asOf = asOf;
            this.planned = schedule.plannedCount();
            this.held = schedule.completedCount(asOf);
            for (ClassMember member : roster) marks.put(member.getStudent().getId(), new HashMap<>());
        }

        List<ClassMember> roster() {
            return roster;
        }

        AttendanceSummaryResponse summary(UUID studentId) {
            long people = studentId == null ? roster.size() : 1;
            long present = presentCount(studentId, mark -> completed(mark.lesson, asOf));
            long absent = marksFor(studentId).filter(mark -> mark.status == AttendanceStatus.ABSENT).count();
            return AttendanceSummaryResponse.of(planned, held, closed, present, held * people, absent, planned * people);
        }

        AttendanceSummaryResponse on(LocalDate day) {
            var lessons = schedule.on(day);
            long heldOnDay = lessons.values().stream().filter(item -> completed(item, asOf)).count();
            long present = presentCount(null, mark -> day.equals(mark.lesson.getDate()) && completed(mark.lesson, asOf));
            long absent = marksFor(null)
                    .filter(mark -> day.equals(mark.lesson.getDate()) && mark.status == AttendanceStatus.ABSENT)
                    .count();
            return AttendanceSummaryResponse.of(lessons.size(), heldOnDay, closedByDate.getOrDefault(day, 0L),
                    present, heldOnDay * roster.size(), absent, (long) lessons.size() * roster.size());
        }

        private long presentCount(UUID studentId, Predicate<Mark> lessonFilter) {
            return marksFor(studentId).filter(mark -> mark.status == AttendanceStatus.PRESENT)
                    .filter(lessonFilter).count();
        }

        private Stream<Mark> marksFor(UUID studentId) {
            if (studentId == null) return marks.values().stream().flatMap(values -> values.values().stream());
            return marks.getOrDefault(studentId, Map.of()).values().stream();
        }
    }

    private record ResolvedSession(ClassResults course, TodayScheduleItem lesson, boolean keyed) {}

    private record Mark(TodayScheduleItem lesson, boolean keyed, AttendanceStatus status) {
        Mark preferredTo(Mark other) {
            if (keyed != other.keyed) return keyed ? this : other;
            return status == AttendanceStatus.PRESENT ? this : other;
        }
    }
}
