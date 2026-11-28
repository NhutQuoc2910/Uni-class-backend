package vn.edu.uit.edulens.service;

import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.dto.response.admin.AdminAttendanceResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminClassDetailResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminClassResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminSemesterPageResponse;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import vn.edu.uit.edulens.repository.CourseClassRepository;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class AdminClassQueryService {

    private final CourseClassRepository classes;
    private final ClassMemberRepository members;
    private final AdminAttendanceStatsService attendance;

    @Transactional(readOnly = true)
    public AdminSemesterPageResponse<AdminClassResponse> listClasses(
            String q, String semester, ClassStatus status, int page, int size
    ) {
        Page<CourseClass> courses = findClasses(q, semester, status, page, size);
        Map<UUID, Long> counts = courses.isEmpty()
                ? Map.of()
                : members.countByClassIds(courses.map(CourseClass::getId).getContent()).stream()
                        .collect(Collectors.toMap(ClassMemberRepository.ClassMemberCount::getClassId,
                                ClassMemberRepository.ClassMemberCount::getMemberCount));
        return AdminSemesterPageResponse.from(
                courses.map(course -> AdminClassResponse.from(course, counts.getOrDefault(course.getId(), 0L))),
                classes.findAvailableSemesters());
    }

    @Transactional(readOnly = true)
    public AdminClassDetailResponse getClassDetail(UUID id) {
        CourseClass course = classes.findById(id).orElseThrow(() -> new AppException(ErrorCode.CLASS_NOT_FOUND));
        AdminClassResponse row = AdminClassResponse.from(course, members.countByCourseClassId(id));
        return AdminClassDetailResponse.from(row, course.getRoom(), attendance.summarize(List.of(course)).get(id));
    }

    @Transactional(readOnly = true)
    public AdminSemesterPageResponse<AdminAttendanceResponse> listAttendance(String semester, int page, int size) {
        Page<CourseClass> courses = findClasses(null, semester, null, page, size);
        Map<UUID, AdminAttendanceResponse> totals = attendance.summarize(courses.getContent());
        return AdminSemesterPageResponse.from(
                courses.map(course -> totals.get(course.getId())), classes.findAvailableSemesters());
    }

    private Page<CourseClass> findClasses(String q, String semester, ClassStatus status, int page, int size) {
        Specification<CourseClass> filters = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (semester != null && !semester.isBlank()) {
                predicates.add(cb.equal(root.get("semester"), semester.strip()));
            }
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
        return classes.findAll(filters, AdminQuery.page(page, size, "code"));
    }
}
