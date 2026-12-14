package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.dto.request.admin.AdminSemesterRequest;
import vn.edu.uit.edulens.dto.response.SemesterItem;
import vn.edu.uit.edulens.dto.response.admin.AdminSemesterResponse;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.Semester;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.entity.enums.SemesterStatus;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.SemesterRepository;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import static vn.edu.uit.edulens.service.AdminAuditService.addChangedField;

@Service
@RequiredArgsConstructor
public class SemesterService {
    private static final Comparator<Semester> NEWEST_FIRST = Comparator
            .comparing(Semester::getStartDate, Comparator.nullsLast(Comparator.reverseOrder()))
            .thenComparing(Semester::getId);
    private static final Comparator<Semester> EARLIEST_FIRST = Comparator
            .comparing(Semester::getStartDate).thenComparing(Semester::getId);

    private final SemesterRepository semesters;
    private final CourseClassRepository classes;
    private final Clock clock;
    private final AdminAuditService audit;
    private final vn.edu.uit.edulens.repository.NotificationEventStore notifications;

    @Transactional(readOnly = true)
    public List<AdminSemesterResponse> listAdmin(SemesterStatus status, boolean selectableOnly) {
        Instant now = clock.instant();
        List<Semester> matching = semesters.findAll().stream()
                .filter(semester -> status == null || ClassEnrollmentPolicy.effectiveStatus(semester, now) == status)
                .filter(semester -> !selectableOnly || ClassEnrollmentPolicy.isSelectable(semester, now))
                .sorted(NEWEST_FIRST).toList();
        UUID defaultId = defaultSemester(matching, now);
        if (matching.isEmpty()) return List.of();

        var counts = classes.countClassesBySemester(matching.stream().map(Semester::getId).toList()).stream()
                .collect(Collectors.toMap(CourseClassRepository.SemesterClassCount::getSemesterId, Function.identity()));
        return matching.stream().map(semester -> {
            var count = counts.get(semester.getId());
            return response(semester, now, count == null ? 0 : count.getClassCount(),
                    count == null ? 0 : count.getActiveClassCount(), semester.getId().equals(defaultId));
        }).toList();
    }

    @Transactional(readOnly = true)
    public List<SemesterItem> listForUser() {
        Instant now = clock.instant();
        return semesters.findAll().stream().sorted(NEWEST_FIRST)
                .map(semester -> new SemesterItem(semester.getId(), semester.getName(), semester.getStartDate(),
                        semester.getEndDate(), ClassEnrollmentPolicy.effectiveStatus(semester, now)))
                .toList();
    }

    @Transactional
    public AdminSemesterResponse create(UUID actorId, AdminSemesterRequest request) {
        Instant now = clock.instant();
        Semester semester = Semester.builder().createdAt(now).build();
        applyConfiguration(semester, request, now);
        Semester created = save(semester);
        audit.record(actorId, "SEMESTER", created.getId().toString(), "CREATE", List.of());
        return response(created, now, 0, 0, false);
    }

    @Transactional
    public AdminSemesterResponse update(UUID actorId, UUID id, AdminSemesterRequest request) {
        Semester semester = findForUpdate(id);
        if (semester.getStatus() == SemesterStatus.ARCHIVED) {
            throw new AppException(ErrorCode.SEMESTER_ARCHIVED);
        }
        List<CourseClass> courses = classes.findForUpdateBySemesterId(id);
        Instant now = clock.instant();
        if (!ClassEnrollmentPolicy.isConfigured(semester) && !request.autoArchiveAt().isAfter(now)) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Mốc lưu trữ khi xác nhận kỳ cũ phải ở tương lai");
        }
        var previous = response(semester, now, 0, 0, false);
        applyConfiguration(semester, request, now);
        long activeClassCount = 0;
        for (CourseClass course : courses) {
            if (course.getStatus() == ClassStatus.ACTIVE) {
                activeClassCount++;
                try {
                    ClassEnrollmentPolicy.validateWindow(semester, course.getEnrollmentOpenAt(), course.getEnrollmentCloseAt());
                } catch (AppException ex) {
                    throw new AppException(ErrorCode.INVALID_INPUT,
                            "Khung đăng ký của lớp " + course.getCode() + " không hợp lệ với lịch học kỳ");
                }
            }
            if (!semester.getName().equals(course.getSemester())) {
                course.setSemester(semester.getName());
            }
        }
        var updated = response(save(semester), now, courses.size(), activeClassCount, false);
        var changed = new ArrayList<String>();
        addChangedField(changed, "name", previous.name(), updated.name());
        addChangedField(changed, "startDate", previous.startDate(), updated.startDate());
        addChangedField(changed, "endDate", previous.endDate(), updated.endDate());
        addChangedField(changed, "enrollmentOpenAt", previous.enrollmentOpenAt(), updated.enrollmentOpenAt());
        addChangedField(changed, "enrollmentCloseAt", previous.enrollmentCloseAt(), updated.enrollmentCloseAt());
        addChangedField(changed, "autoArchiveAt", previous.autoArchiveAt(), updated.autoArchiveAt());
        addChangedField(changed, "status", previous.status(), updated.status());
        if (!changed.isEmpty()) {
            audit.record(actorId, "SEMESTER", id.toString(), "UPDATE", changed);
        }
        return updated;
    }

    @Transactional
    public void delete(UUID actorId, UUID id) {
        Semester semester = findForUpdate(id);
        for (CourseClass course : classes.findForUpdateBySemesterId(id)) {
            notifications.deleteForClass(course.getId());
        }
        semesters.delete(semester);
        audit.record(actorId, "SEMESTER", id.toString(), "DELETE", List.of());
    }

    @Transactional
    public void activateIfStarted(UUID id) {
        semesters.findForUpdateById(id).ifPresent(semester -> {
            Instant now = clock.instant();
            if (semester.getStatus() == SemesterStatus.UPCOMING && ClassEnrollmentPolicy.isSelectable(semester, now)
                    && ClassEnrollmentPolicy.effectiveStatus(semester, now) == SemesterStatus.ACTIVE) {
                semester.setStatus(SemesterStatus.ACTIVE);
                semester.setUpdatedAt(now);
            }
        });
    }

    private Semester findForUpdate(UUID id) {
        return semesters.findForUpdateById(id).orElseThrow(() -> new AppException(ErrorCode.SEMESTER_NOT_FOUND));
    }

    private void applyConfiguration(Semester semester, AdminSemesterRequest request, Instant now) {
        String name = semesters.normalizeName(request.name());
        if (name.isEmpty() || name.codePointCount(0, name.length()) > 50) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Tên học kỳ phải có từ 1 đến 50 ký tự");
        }
        if (request.startDate().isAfter(request.endDate())
                || !request.enrollmentOpenAt().isBefore(request.enrollmentCloseAt())
                || request.enrollmentCloseAt().isAfter(request.autoArchiveAt())) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Các mốc thời gian học kỳ không hợp lệ");
        }
        if (semesters.findByNormalizedName(name).filter(other -> !other.getId().equals(semester.getId())).isPresent()) {
            throw new AppException(ErrorCode.SEMESTER_ALREADY_EXISTS);
        }
        semester.setName(name);
        semester.setStartDate(request.startDate());
        semester.setEndDate(request.endDate());
        semester.setEnrollmentOpenAt(request.enrollmentOpenAt());
        semester.setEnrollmentCloseAt(request.enrollmentCloseAt());
        semester.setAutoArchiveAt(request.autoArchiveAt());
        semester.setStatus(ClassEnrollmentPolicy.effectiveStatus(semester, now));
        semester.setUpdatedAt(now);
    }

    private Semester save(Semester semester) {
        try {
            return semesters.saveAndFlush(semester);
        } catch (DataIntegrityViolationException ex) {
            if (ex.getCause() instanceof ConstraintViolationException violation
                    && "uq_semesters_name_lower".equals(violation.getConstraintName())) {
                throw new AppException(ErrorCode.SEMESTER_ALREADY_EXISTS);
            }
            throw ex;
        }
    }

    private UUID defaultSemester(List<Semester> matching, Instant now) {
        LocalDate today = now.atZone(ScheduleService.SCHOOL_ZONE).toLocalDate();
        List<Semester> selectable = matching.stream()
                .filter(semester -> ClassEnrollmentPolicy.isSelectable(semester, now)).toList();
        return selectable.stream().filter(semester -> !today.isBefore(semester.getStartDate())
                        && !today.isAfter(semester.getEndDate()))
                .min(NEWEST_FIRST)
                .or(() -> selectable.stream().filter(semester -> today.isBefore(semester.getStartDate())).min(EARLIEST_FIRST))
                .map(Semester::getId).orElse(null);
    }

    private AdminSemesterResponse response(Semester semester, Instant now, long count, long active, boolean selected) {
        return new AdminSemesterResponse(semester.getId(), semester.getName(), semester.getStartDate(),
                semester.getEndDate(), semester.getEnrollmentOpenAt(), semester.getEnrollmentCloseAt(),
                semester.getAutoArchiveAt(), semester.getStatus(), ClassEnrollmentPolicy.effectiveStatus(semester, now),
                semester.getArchivedAt(), count, active,
                semester.getStatus() != SemesterStatus.ARCHIVED && !ClassEnrollmentPolicy.isConfigured(semester), selected);
    }
}
