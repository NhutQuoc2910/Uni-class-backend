package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.dto.response.ScheduleExceptionResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminPageResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminPublishedGradeItem;
import vn.edu.uit.edulens.entity.enums.ScheduleExceptionStatus;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.ScheduleExceptionRepository;
import vn.edu.uit.edulens.repository.SubmissionRepository;

import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AdminClassLearningQueryService {
    private final CourseClassRepository classes;
    private final ScheduleExceptionRepository scheduleExceptions;
    private final SubmissionRepository submissions;

    public AdminPageResponse<ScheduleExceptionResponse> listScheduleExceptions(UUID classId, int page, int size) {
        var paging = AdminQuery.page(page, size, "originalDate");
        requireClass(classId);
        return AdminPageResponse.from(scheduleExceptions.findByCourseClassIdAndStatus(
                classId, ScheduleExceptionStatus.PUBLISHED, paging).map(ScheduleService::toExceptionResponse));
    }

    public AdminPageResponse<AdminPublishedGradeItem> listPublishedGrades(
            UUID classId, UUID studentId, String q, int page, int size) {
        var paging = AdminQuery.page(page, size, Sort.unsorted());
        requireClass(classId);
        var search = q == null || q.isBlank() ? null : AdminQuery.likePattern(q);
        return AdminPageResponse.from(submissions.findPublishedGrades(classId, studentId, search, paging));
    }

    private void requireClass(UUID classId) {
        if (!classes.existsById(classId)) {
            throw new AppException(ErrorCode.CLASS_NOT_FOUND);
        }
    }
}
