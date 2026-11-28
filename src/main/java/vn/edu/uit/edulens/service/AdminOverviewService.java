package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.dto.response.admin.AdminOverviewResponse;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.repository.AssignmentRepository;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.SubmissionRepository;
import vn.edu.uit.edulens.repository.UserRepository;

import java.util.List;

@Service
@RequiredArgsConstructor
public class AdminOverviewService {

    private static final String LECTURER_GRADE_PLACEHOLDER = "graded-by-lecturer";

    private final UserRepository users;
    private final CourseClassRepository classes;
    private final AssignmentRepository assignments;
    private final SubmissionRepository submissions;

    @Transactional(readOnly = true)
    public AdminOverviewResponse getOverview() {
        return new AdminOverviewResponse(
                users.countByRoleIn(List.of(Role.ROLE_STUDENT, Role.ROLE_LECTURER)),
                classes.count(),
                assignments.count(),
                submissions.countByFileUrlNot(LECTURER_GRADE_PLACEHOLDER)
        );
    }
}
