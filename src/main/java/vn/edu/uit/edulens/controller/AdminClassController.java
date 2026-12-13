package vn.edu.uit.edulens.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.uit.edulens.dto.response.ApiResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminClassDetailResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminClassResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminSemesterPageResponse;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.service.AdminClassArchiveService;
import vn.edu.uit.edulens.service.AdminClassQueryService;
import vn.edu.uit.edulens.service.AdminClassManagementService;
import vn.edu.uit.edulens.dto.request.admin.AdminClassUpsertRequest;
import vn.edu.uit.edulens.dto.request.admin.AdminClassMemberRequest;
import vn.edu.uit.edulens.service.AdminClassMemberService;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/classes")
@RequiredArgsConstructor
public class AdminClassController {

    private final AdminClassQueryService classQueryService;
    private final AdminClassArchiveService classArchiveService;
    private final AdminClassManagementService classManagementService;
    private final AdminClassMemberService classMemberService;

    @PostMapping
    public ApiResponse<AdminClassResponse> create(@Valid @RequestBody AdminClassUpsertRequest request) {
        return ApiResponse.success("Tạo lớp học mới thành công", classManagementService.create(request));
    }

    @PutMapping("/{id}")
    public ApiResponse<AdminClassResponse> update(@PathVariable UUID id, @Valid @RequestBody AdminClassUpsertRequest request) {
        return ApiResponse.success("Đã cập nhật lớp học", classManagementService.update(id, request));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable UUID id) {
        classManagementService.delete(id);
        return ApiResponse.success("Đã xóa vĩnh viễn lớp học", null);
    }

    @PostMapping("/{id}/members")
    public ApiResponse<Void> addMember(@PathVariable UUID id, @Valid @RequestBody AdminClassMemberRequest request) {
        classMemberService.add(id, request.studentId(), request.allowOverCapacity());
        return ApiResponse.success("Đã thêm sinh viên vào lớp học", null);
    }

    @DeleteMapping("/{id}/members/{studentId}")
    public ApiResponse<Void> removeMember(@PathVariable UUID id, @PathVariable UUID studentId) {
        classMemberService.remove(id, studentId);
        return ApiResponse.success("Đã gỡ sinh viên khỏi lớp học", null);
    }

    @GetMapping
    public ApiResponse<AdminSemesterPageResponse<AdminClassResponse>> list(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String semester,
            @RequestParam(required = false) UUID semesterId,
            @RequestParam(required = false) ClassStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ApiResponse.success(classQueryService.listClasses(q, semester, semesterId, status, page, size));
    }

    @PutMapping("/{id}/archive")
    public ApiResponse<AdminClassResponse> archive(@PathVariable UUID id) {
        return ApiResponse.success("Đã lưu trữ lớp học", classArchiveService.archive(id));
    }

    @PutMapping("/{id}/restore")
    public ApiResponse<AdminClassResponse> restore(@PathVariable UUID id) {
        return ApiResponse.success("Đã khôi phục lớp học", classArchiveService.restore(id));
    }

    @GetMapping("/{id}")
    public ApiResponse<AdminClassDetailResponse> detail(@PathVariable UUID id) {
        return ApiResponse.success(classQueryService.getClassDetail(id));
    }
}
