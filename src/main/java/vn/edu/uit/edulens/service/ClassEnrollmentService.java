package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.dto.response.CourseClassItem;
import vn.edu.uit.edulens.dto.response.OpenCourseClassItem;
import vn.edu.uit.edulens.entity.ClassSchedule;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.enums.EnrollmentVisibility;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import vn.edu.uit.edulens.repository.ClassScheduleRepository;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.UserRepository;

import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.joining;
import static java.util.stream.Collectors.toMap;

@Service
@RequiredArgsConstructor
public class ClassEnrollmentService {
    private static final DateTimeFormatter SHORT_TIME = DateTimeFormatter.ofPattern("HH:mm");

    private final CourseClassRepository classes;
    private final ClassMemberRepository members;
    private final ClassScheduleRepository schedules;
    private final UserRepository users;
    private final ClassRosterService roster;
    private final ClassService classService;
    private final Clock clock;

    @Transactional(readOnly = true)
    public List<OpenCourseClassItem> listOpen(UUID studentId, String q, UUID semesterId) {
        Instant now = clock.instant();
        String pattern = q == null || q.isBlank() ? "" : AdminQuery.likePattern(q);
        var open = classes.findEnrollmentCandidates(semesterId, pattern).stream()
                .filter(course -> ClassEnrollmentPolicy.visibility(course, now) == EnrollmentVisibility.PUBLIC)
                .toList();
        if (open.isEmpty()) {
            return List.of();
        }

        List<UUID> ids = open.stream().map(CourseClass::getId).toList();
        var counts = members.countByClassIds(ids).stream().collect(toMap(
                ClassMemberRepository.ClassMemberCount::getClassId, ClassMemberRepository.ClassMemberCount::getMemberCount));
        var enrolled = new HashSet<>(members.findEnrolledClassIds(studentId, ids));
        var weeklySchedules = schedules.findByCourseClassIdIn(ids).stream()
                .collect(groupingBy(schedule -> schedule.getCourseClass().getId()));

        return open.stream().map(course -> {
            UUID id = course.getId();
            long count = counts.getOrDefault(id, 0L);
            var window = ClassEnrollmentPolicy.window(course);
            return new OpenCourseClassItem(id, course.getCode(), course.getName(), course.getAcademicSemester().getId(),
                    course.getSemester(), course.getRoom(), course.getLecturer().getFullName(), count,
                    course.getMaxStudents(), count >= course.getMaxStudents(), enrolled.contains(id),
                    window.openAt(), window.closeAt(), course.getVisibilityOverride(), summarize(weeklySchedules.get(id)));
        }).toList();
    }

    @Transactional
    public CourseClassItem enroll(UUID studentId, UUID classId) {
        CourseClass course = roster.lockActiveClass(classId);
        requirePublic(course, clock.instant());
        var student = users.findById(studentId).orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
        roster.add(course, student, false, ErrorCode.ACCOUNT_LOCKED);
        // If an attendance lock delayed the operation past the cutoff, roll back the roster change.
        Instant now = clock.instant();
        requirePublic(course, now);
        return classService.buildCourseClassItem(course, studentId, Role.ROLE_STUDENT, now);
    }

    @Transactional
    public void leave(UUID studentId, UUID classId) {
        CourseClass course = roster.lockActiveClass(classId);
        requirePublic(course, clock.instant());
        roster.withdraw(course, studentId);
        requirePublic(course, clock.instant());
    }

    private void requirePublic(CourseClass course, Instant now) {
        if (ClassEnrollmentPolicy.visibility(course, now) != EnrollmentVisibility.PUBLIC) {
            throw new AppException(ErrorCode.ENROLLMENT_CLOSED);
        }
    }

    private String summarize(List<ClassSchedule> weeklySchedules) {
        if (weeklySchedules == null) {
            return null;
        }
        return weeklySchedules.stream()
                .sorted(Comparator.comparing(ClassSchedule::getDayOfWeek)
                        .thenComparing(ClassSchedule::getStartTime).thenComparing(ClassSchedule::getEndTime))
                .map(schedule -> {
                    int day = schedule.getDayOfWeek();
                    String weekday = day == 7 ? "CN" : "T" + (day + 1);
                    return weekday + " " + SHORT_TIME.format(schedule.getStartTime()) + "–"
                            + SHORT_TIME.format(schedule.getEndTime());
                })
                .distinct().collect(joining(", "));
    }
}
