package vn.edu.uit.edulens.service;

import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.dto.response.admin.AdminAttendanceResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminClassDetailResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminClassMemberItem;
import vn.edu.uit.edulens.dto.response.admin.AdminClassResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminClassScheduleItem;
import vn.edu.uit.edulens.dto.response.admin.AdminSemesterPageResponse;
import vn.edu.uit.edulens.entity.AttendanceSession;
import vn.edu.uit.edulens.entity.ClassMember;
import vn.edu.uit.edulens.entity.ClassSchedule;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.entity.enums.SessionStatus;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.AssignmentRepository;
import vn.edu.uit.edulens.repository.AttendanceRecordRepository;
import vn.edu.uit.edulens.repository.AttendanceSessionRepository;
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import vn.edu.uit.edulens.repository.ClassScheduleRepository;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.MaterialRepository;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class AdminClassQueryService {

    private final CourseClassRepository classes;
    private final ClassMemberRepository members;
    private final AdminAttendanceStatsService attendance;
    private final AssignmentRepository assignments;
    private final MaterialRepository materials;
    private final AttendanceSessionRepository sessions;
    private final ClassScheduleRepository schedules;
    private final AttendanceRecordRepository records;
    private final Clock clock;

    @Transactional(readOnly = true)
    public AdminSemesterPageResponse<AdminClassResponse> listClasses(
            String q, String semester, ClassStatus status, int page, int size
    ) {
        return listClasses(q, semester, null, status, page, size);
    }

    @Transactional(readOnly = true)
    public AdminSemesterPageResponse<AdminClassResponse> listClasses(
            String q, String semester, UUID semesterId, ClassStatus status, int page, int size
    ) {
        Page<CourseClass> courses = findClasses(q, semester, semesterId, status, page, size);
        Map<UUID, Long> counts = courses.isEmpty()
                ? Map.of()
                : members.countByClassIds(courses.map(CourseClass::getId).getContent()).stream()
                        .collect(Collectors.toMap(ClassMemberRepository.ClassMemberCount::getClassId,
                                ClassMemberRepository.ClassMemberCount::getMemberCount));
        Instant now = clock.instant();
        return AdminSemesterPageResponse.from(
                courses.map(course -> AdminClassResponse.from(course, counts.getOrDefault(course.getId(), 0L), now)),
                classes.findAvailableSemesters());
    }

    @Transactional(readOnly = true)
    public AdminClassDetailResponse getClassDetail(UUID id) {
        CourseClass course = classes.findById(id).orElseThrow(() -> new AppException(ErrorCode.CLASS_NOT_FOUND));
        List<ClassMember> memberEntities = members.findWithStudentByCourseClassId(id);
        AdminClassResponse row = AdminClassResponse.from(course, memberEntities.size(), clock.instant());
        AdminAttendanceResponse stats = attendance.summarize(List.of(course)).get(id);

        long assignmentCount = assignments.countByCourseClassId(id);
        long materialCount = materials.countByCourseClassId(id);
        long openSessionCount = sessions.countByCourseClassIdAndStatus(id, SessionStatus.OPEN);

        List<AdminClassScheduleItem> scheduleItems = schedules.findByCourseClassId(id).stream()
                .sorted(Comparator.comparing(ClassSchedule::getDayOfWeek, Comparator.nullsLast(Integer::compareTo))
                        .thenComparing(ClassSchedule::getStartTime, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(ClassSchedule::getId, Comparator.nullsLast(Comparator.naturalOrder())))
                .map(AdminClassScheduleItem::from)
                .toList();

        List<AttendanceSession> closedSessions = sessions.findByCourseClassIdOrderByCreatedAtDesc(id).stream()
                .filter(s -> s.getStatus() == SessionStatus.CLOSED)
                .toList();

        Map<UUID, Set<UUID>> presentByStudent = new HashMap<>();
        if (!closedSessions.isEmpty()) {
            for (AttendanceRecordRepository.PresentSessionStudent rowRecord : records.findPresentSessionStudentsByClassId(id)) {
                presentByStudent
                        .computeIfAbsent(rowRecord.getStudentId(), ignored -> new HashSet<>())
                        .add(rowRecord.getSessionId());
            }
        }

        Map<UUID, Set<UUID>> sealedByStudent = new HashMap<>();
        if (closedSessions.stream().anyMatch(session -> session.getOccurrenceKey() != null)) {
            for (var rowRecord : records.findSealedSessionStudentsByClassId(id)) {
                sealedByStudent.computeIfAbsent(rowRecord.getStudentId(), ignored -> new HashSet<>())
                        .add(rowRecord.getSessionId());
            }
        }

        List<AdminClassMemberItem> memberItems = memberEntities.stream()
                .filter(m -> m.getStudent() != null)
                .sorted(Comparator.comparing((ClassMember m) -> m.getStudent().getFullName(),
                                Comparator.nullsLast(String::compareToIgnoreCase))
                        .thenComparing(m -> m.getStudent().getId()))
                .map(member -> toMemberItem(member, closedSessions, presentByStudent, sealedByStudent))
                .toList();

        return AdminClassDetailResponse.from(
                row,
                course.getRoom(),
                stats,
                course.getInviteCode(),
                course.getCreatedAt(),
                assignmentCount,
                materialCount,
                openSessionCount,
                scheduleItems,
                memberItems
        );
    }

    @Transactional(readOnly = true)
    public AdminSemesterPageResponse<AdminAttendanceResponse> listAttendance(String semester, int page, int size) {
        return listAttendance(semester, null, page, size);
    }

    @Transactional(readOnly = true)
    public AdminSemesterPageResponse<AdminAttendanceResponse> listAttendance(
            String semester, UUID semesterId, int page, int size
    ) {
        Page<CourseClass> courses = findClasses(null, semester, semesterId, null, page, size);
        Map<UUID, AdminAttendanceResponse> totals = attendance.summarize(courses.getContent());
        return AdminSemesterPageResponse.from(
                courses.map(course -> totals.get(course.getId())), classes.findAvailableSemesters());
    }

    private AdminClassMemberItem toMemberItem(
            ClassMember member,
            List<AttendanceSession> closedSessions,
            Map<UUID, Set<UUID>> presentByStudent,
            Map<UUID, Set<UUID>> sealedByStudent
    ) {
        User student = member.getStudent();
        Set<UUID> presentSessionIds = presentByStudent.getOrDefault(student.getId(), Set.of());
        Set<UUID> sealedSessionIds = sealedByStudent.getOrDefault(student.getId(), Set.of());
        long eligible = 0;
        long present = 0;
        for (AttendanceSession session : closedSessions) {
            boolean expected = session.getOccurrenceKey() != null
                    ? sealedSessionIds.contains(session.getId())
                    : member.getJoinedAt() != null && session.getCreatedAt() != null
                            && !member.getJoinedAt().isAfter(session.getCreatedAt());
            if (expected) {
                eligible++;
                if (presentSessionIds.contains(session.getId())) {
                    present++;
                }
            }
        }
        long absent = eligible - present;
        Double absenceRate = eligible == 0 ? null : roundOneDecimal(absent, eligible);
        boolean warning = isAbsenceWarning(absent, eligible);
        return new AdminClassMemberItem(
                student.getId(),
                student.getFullName(),
                student.getEmail(),
                normalizeCode(student.getStudentId()),
                member.getJoinedAt(),
                present,
                eligible,
                absenceRate,
                warning
        );
    }

    static String normalizeCode(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    static boolean isAbsenceWarning(long absentCount, long expectedCount) {
        return expectedCount > 0 && 5L * absentCount > expectedCount;
    }

    static double roundOneDecimal(long numerator, long denominator) {
        return Math.round(1000.0 * numerator / denominator) / 10.0;
    }

    static final Sort CLASS_SORT = Sort.by("code", "id");

    private Page<CourseClass> findClasses(
            String q, String semester, UUID semesterId, ClassStatus status, int page, int size
    ) {
        return classes.findAll(buildClassSpec(q, semester, semesterId, status), AdminQuery.page(page, size, "code"));
    }

    Specification<CourseClass> buildClassSpec(String q, String semester, UUID semesterId, ClassStatus status) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            AdminQuery.addSemesterFilter(predicates, root, cb, semester, semesterId);
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (q != null && !q.isBlank()) {
                String search = AdminQuery.likePattern(q);
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("code")), search, '!'),
                        cb.like(cb.lower(root.get("name")), search, '!')
                ));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }
}
