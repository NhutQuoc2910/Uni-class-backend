package vn.edu.uit.edulens.service;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.CourseClassRepository;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

final class AdminQuery {

    private AdminQuery() {
    }

    static Pageable page(int page, int size, String sortField) {
        return page(page, size, Sort.by(sortField, "id"));
    }

    static Pageable page(int page, int size, Sort sort) {
        if (page < 0 || size < 1 || size > 100 || (long) page * size > Integer.MAX_VALUE) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Thông tin phân trang không hợp lệ");
        }
        return PageRequest.of(page, size, sort);
    }

    static List<CourseClass> findScopedClasses(CourseClassRepository classes, String semester, UUID semesterId) {
        if (semesterId != null) {
            return classes.findWithLecturerBySemesterId(semesterId);
        }
        return semester == null || semester.isBlank()
                ? classes.findAllWithLecturer()
                : classes.findWithLecturerBySemester(semester.strip());
    }

    static void addSemesterFilter(
            List<Predicate> predicates, Path<CourseClass> course, CriteriaBuilder cb, String semester, UUID semesterId
    ) {
        if (semesterId != null) {
            predicates.add(cb.equal(course.get("academicSemester").get("id"), semesterId));
        } else if (semester != null && !semester.isBlank()) {
            predicates.add(cb.equal(course.get("semester"), semester.strip()));
        }
    }

    static String likePattern(String q) {
        return "%" + q.strip().toLowerCase(Locale.ROOT)
                .replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }
}
