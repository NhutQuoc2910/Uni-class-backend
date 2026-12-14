package vn.edu.uit.edulens.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.uit.edulens.dto.response.ApiResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminAcademicsSummaryResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminAssignmentDetailResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminAssignmentItem;
import vn.edu.uit.edulens.dto.response.admin.AdminAssignmentStatus;
import vn.edu.uit.edulens.dto.response.admin.AdminMaterialCategory;
import vn.edu.uit.edulens.dto.response.admin.AdminMaterialItem;
import vn.edu.uit.edulens.dto.response.admin.AdminSemesterPageResponse;
import vn.edu.uit.edulens.security.CustomUserDetails;
import vn.edu.uit.edulens.service.AdminAcademicDeletionService;
import vn.edu.uit.edulens.service.AdminAcademicsService;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/academics")
@RequiredArgsConstructor
public class AdminAcademicsController {

    private final AdminAcademicsService academicsService;

    private final AdminAcademicDeletionService deletion;

    @DeleteMapping("/assignments/{id}")
    public ApiResponse<Void> deleteAssignment(@PathVariable UUID id, @AuthenticationPrincipal CustomUserDetails admin) {
        deletion.deleteAssignment(admin.getId(), id);
        return ApiResponse.success("Đã xóa bài tập", null);
    }

    @DeleteMapping("/materials/{id}")
    public ApiResponse<Void> deleteMaterial(@PathVariable UUID id, @AuthenticationPrincipal CustomUserDetails admin) {
        deletion.deleteMaterial(admin.getId(), id);
        return ApiResponse.success("Đã xóa học liệu hoặc thông báo", null);
    }

    @GetMapping("/summary")
    public ApiResponse<AdminAcademicsSummaryResponse> summary(
            @RequestParam(required = false) String semester,
            @RequestParam(required = false) UUID semesterId,
            @RequestParam(required = false) UUID classId
    ) {
        return ApiResponse.success(academicsService.getSummary(semester, semesterId, classId));
    }

    @GetMapping("/assignments")
    public ApiResponse<AdminSemesterPageResponse<AdminAssignmentItem>> assignments(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String semester,
            @RequestParam(required = false) UUID semesterId,
            @RequestParam(required = false) UUID classId,
            @RequestParam(required = false) AdminAssignmentStatus status,
            @RequestParam(required = false) Boolean hasUngraded,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ApiResponse.success(
                academicsService.listAssignments(q, semester, semesterId, classId, status, hasUngraded, page, size)
        );
    }

    @GetMapping("/assignments/{id}")
    public ApiResponse<AdminAssignmentDetailResponse> assignmentDetail(@PathVariable UUID id) {
        return ApiResponse.success(academicsService.getAssignmentDetail(id));
    }

    @GetMapping("/materials/{id}")
    public ApiResponse<AdminMaterialItem> materialDetail(@PathVariable UUID id) {
        return ApiResponse.success(academicsService.getMaterialDetail(id));
    }

    @GetMapping("/materials")
    public ApiResponse<AdminSemesterPageResponse<AdminMaterialItem>> materials(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String semester,
            @RequestParam(required = false) UUID semesterId,
            @RequestParam(required = false) UUID classId,
            @RequestParam(required = false) AdminMaterialCategory category,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ApiResponse.success(
                academicsService.listMaterials(q, semester, semesterId, classId, category, page, size)
        );
    }
}
