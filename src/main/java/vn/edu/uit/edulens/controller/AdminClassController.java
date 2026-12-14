package vn.edu.uit.edulens.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.uit.edulens.dto.response.ApiResponse;
import vn.edu.uit.edulens.dto.response.ScheduleExceptionResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminClassDetailResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminClassResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminPageResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminPublishedGradeItem;
import vn.edu.uit.edulens.dto.response.admin.AdminSemesterPageResponse;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.security.CustomUserDetails;
import vn.edu.uit.edulens.service.ClassWriteRequestService;
import vn.edu.uit.edulens.service.AdminClassArchiveService;
import vn.edu.uit.edulens.service.AdminClassLearningQueryService;
import vn.edu.uit.edulens.service.AdminClassQueryService;
import vn.edu.uit.edulens.service.AdminClassManagementService;
import vn.edu.uit.edulens.dto.request.admin.AdminClassUpsertRequest;
import vn.edu.uit.edulens.dto.request.admin.AdminClassMemberRequest;
import vn.edu.uit.edulens.dto.request.admin.RestoreAdminClassRequest;
import vn.edu.uit.edulens.service.AdminClassMemberService;

import java.util.UUID;
import java.util.function.Supplier;

import static vn.edu.uit.edulens.service.ClassWriteRequestService.REQUEST_HEADER;

@RestController
@RequestMapping("/api/v1/admin/classes")
@RequiredArgsConstructor
public class AdminClassController {

    private final AdminClassQueryService classQueryService;
    private final AdminClassLearningQueryService classLearning;
    private final AdminClassArchiveService classArchiveService;
    private final AdminClassManagementService classManagementService;
    private final AdminClassMemberService classMemberService;
    private final ClassWriteRequestService writeRequests;

    @PostMapping
    public ApiResponse<AdminClassResponse> create(
            @Valid @RequestBody AdminClassUpsertRequest request,
            @RequestHeader(name = REQUEST_HEADER, required = false) UUID requestId,
            @AuthenticationPrincipal CustomUserDetails admin
    ) {
        return applyWrite(requestId, admin,
                () -> ApiResponse.success("Tạo lớp học mới thành công", classManagementService.create(actorId(admin), request)));
    }

    @PutMapping("/{id}")
    public ApiResponse<AdminClassResponse> update(
            @PathVariable UUID id,
            @Valid @RequestBody AdminClassUpsertRequest request,
            @RequestHeader(name = REQUEST_HEADER, required = false) UUID requestId,
            @AuthenticationPrincipal CustomUserDetails admin
    ) {
        return applyWrite(requestId, admin,
                () -> ApiResponse.success("Đã cập nhật lớp học", classManagementService.update(actorId(admin), id, request)));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(
            @PathVariable UUID id,
            @RequestHeader(name = REQUEST_HEADER, required = false) UUID requestId,
            @AuthenticationPrincipal CustomUserDetails admin
    ) {
        return applyWrite(requestId, admin, () -> {
            classManagementService.delete(actorId(admin), id);
            return ApiResponse.success("Đã xóa vĩnh viễn lớp học", null);
        });
    }

    @PostMapping("/{id}/members")
    public ApiResponse<Void> addMember(
            @PathVariable UUID id,
            @Valid @RequestBody AdminClassMemberRequest request,
            @RequestHeader(name = REQUEST_HEADER, required = false) UUID requestId,
            @AuthenticationPrincipal CustomUserDetails admin
    ) {
        return applyWrite(requestId, admin, () -> {
            classMemberService.add(actorId(admin), id, request.studentId(), request.allowOverCapacity());
            return ApiResponse.success("Đã thêm sinh viên vào lớp học", null);
        });
    }

    @DeleteMapping("/{id}/members/{studentId}")
    public ApiResponse<Void> removeMember(
            @PathVariable UUID id,
            @PathVariable UUID studentId,
            @RequestHeader(name = REQUEST_HEADER, required = false) UUID requestId,
            @AuthenticationPrincipal CustomUserDetails admin
    ) {
        return applyWrite(requestId, admin, () -> {
            classMemberService.remove(actorId(admin), id, studentId);
            return ApiResponse.success("Đã gỡ sinh viên khỏi lớp học", null);
        });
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
    public ApiResponse<AdminClassResponse> archive(
            @PathVariable UUID id,
            @RequestHeader(name = REQUEST_HEADER, required = false) UUID requestId,
            @AuthenticationPrincipal CustomUserDetails admin
    ) {
        return applyWrite(requestId, admin,
                () -> ApiResponse.success("Đã lưu trữ lớp học", classArchiveService.archive(actorId(admin), id)));
    }

    @PutMapping("/{id}/restore")
    public ApiResponse<AdminClassResponse> restore(
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) RestoreAdminClassRequest request,
            @RequestHeader(name = REQUEST_HEADER, required = false) UUID requestId,
            @AuthenticationPrincipal CustomUserDetails admin
    ) {
        UUID replacement = request == null ? null : request.lecturerId();
        return applyWrite(requestId, admin, () -> ApiResponse.success("Đã khôi phục lớp học",
                classArchiveService.restore(actorId(admin), id, replacement)));
    }

    @GetMapping("/{id}")
    public ApiResponse<AdminClassDetailResponse> detail(@PathVariable UUID id) {
        return ApiResponse.success(classQueryService.getClassDetail(id));
    }

    @GetMapping("/{id}/schedule-exceptions")
    public ApiResponse<AdminPageResponse<ScheduleExceptionResponse>> listScheduleExceptions(
            @PathVariable UUID id,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ApiResponse.success(classLearning.listScheduleExceptions(id, page, size));
    }

    @GetMapping("/{id}/published-grades")
    public ApiResponse<AdminPageResponse<AdminPublishedGradeItem>> listPublishedGrades(
            @PathVariable UUID id,
            @RequestParam(required = false) UUID studentId,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ApiResponse.success(classLearning.listPublishedGrades(id, studentId, q, page, size));
    }

    private <T> ApiResponse<T> applyWrite(
            UUID requestId, CustomUserDetails admin, Supplier<ApiResponse<T>> write
    ) {
        if (requestId == null) return write.get();
        return writeRequests.apply(actorId(admin), requestId, write);
    }

    private static UUID actorId(CustomUserDetails admin) {
        if (admin == null) throw new AppException(ErrorCode.UNAUTHORIZED);
        return admin.getId();
    }
}
