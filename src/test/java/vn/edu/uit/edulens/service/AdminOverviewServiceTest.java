package vn.edu.uit.edulens.service;

import org.junit.jupiter.api.Test;
import vn.edu.uit.edulens.dto.response.admin.AdminOverviewResponse;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.repository.AssignmentRepository;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.SubmissionRepository;
import vn.edu.uit.edulens.repository.UserRepository;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AdminOverviewServiceTest {

    @Test
    void countsOnlyActualSubmissions() {
        UserRepository users = mock(UserRepository.class);
        CourseClassRepository classes = mock(CourseClassRepository.class);
        AssignmentRepository assignments = mock(AssignmentRepository.class);
        SubmissionRepository submissions = mock(SubmissionRepository.class);
        when(users.countByRoleIn(List.of(Role.ROLE_STUDENT, Role.ROLE_LECTURER))).thenReturn(2L);
        when(classes.count()).thenReturn(3L);
        when(assignments.count()).thenReturn(4L);
        when(submissions.countByFileUrlNot("graded-by-lecturer")).thenReturn(1L);

        AdminOverviewResponse result = new AdminOverviewService(users, classes, assignments, submissions)
                .getOverview();

        assertThat(result).isEqualTo(new AdminOverviewResponse(2, 3, 4, 1));
    }
}
