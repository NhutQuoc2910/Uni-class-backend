package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.dto.request.admin.AdminAcademicUnitCreateRequest;
import vn.edu.uit.edulens.dto.request.admin.AdminAcademicUnitPatchRequest;
import vn.edu.uit.edulens.dto.response.admin.AdminAcademicUnitResponse;
import vn.edu.uit.edulens.dto.response.admin.AdminAcademicUnitResponse.LifecycleStatus;
import vn.edu.uit.edulens.dto.response.admin.AdminPageResponse;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.AcademicUnitRepository;
import vn.edu.uit.edulens.repository.AcademicUnitRepository.Unit;

import java.text.Normalizer;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AdminAcademicUnitService {
    private static final String RESOURCE = "ACADEMIC_UNIT";
    private static final Set<String> EDUCATION_PROGRAMS = Set.of(
            "Đại học chính quy", "Đại học tài năng", "Đại học liên kết quốc tế");

    private final AcademicUnitRepository units;
    private final AdminAuditService audit;
    private final Clock clock;

    @Transactional(readOnly = true)
    public AdminPageResponse<AdminAcademicUnitResponse> list(Role role, LifecycleStatus lifecycleStatus,
                                                             int page, int size) {
        if (role != null) {
            requireCatalogRole(role);
        }
        Boolean archived = lifecycleStatus == null ? null : lifecycleStatus == LifecycleStatus.ARCHIVED;
        return AdminPageResponse.from(units.findPage(role, archived, AdminQuery.page(page, size, "name"))
                .map(AdminAcademicUnitResponse::from));
    }

    @Transactional
    public AdminAcademicUnitResponse create(UUID actorId, AdminAcademicUnitCreateRequest request) {
        Role role = request.role();
        requireCatalogRole(role);
        String name = requiredText(request.name(), "Tên ngành hoặc đơn vị");
        requireRoleFields(role, request.facultyName(), request.educationProgram());
        String faculty = request.facultyName() == null ? null : requiredText(request.facultyName(), "Khoa phụ trách");
        String program = request.educationProgram() == null ? null : educationProgram(request.educationProgram());
        int number = units.nextNumber(role);
        if (number > 99) {
            throw new AppException(ErrorCode.ACADEMIC_UNIT_CODE_EXHAUSTED);
        }

        String catalog = role == Role.ROLE_STUDENT ? "student" : "lecturer";
        String key = String.format(Locale.ROOT, "admin-%s-%02d", catalog, number);
        Unit unit = new Unit(key, role, number, name, faculty, program, null);
        try {
            units.insert(unit);
        } catch (DuplicateKeyException ex) {
            throw new AppException(ErrorCode.ACADEMIC_UNIT_CODE_CONFLICT);
        }
        audit.record(actorId, RESOURCE, key, "CREATE", List.of());
        return AdminAcademicUnitResponse.from(unit);
    }

    @Transactional
    public AdminAcademicUnitResponse update(UUID actorId, String key, AdminAcademicUnitPatchRequest request) {
        Unit current = findForUpdate(key);
        if (current.role() == Role.ROLE_LECTURER) {
            requireRoleFields(current.role(), request.facultyName(), request.educationProgram());
        }
        String name = request.name() == null ? current.name() : requiredText(request.name(), "Tên ngành hoặc đơn vị");
        String faculty = request.facultyName() == null
                ? current.facultyName() : requiredText(request.facultyName(), "Khoa phụ trách");
        String program = request.educationProgram() == null
                ? current.educationProgram() : educationProgram(request.educationProgram());
        List<String> changedFields = new ArrayList<>();
        if (!name.equals(current.name())) changedFields.add("name");
        if (!Objects.equals(faculty, current.facultyName())) changedFields.add("facultyName");
        if (!Objects.equals(program, current.educationProgram())) changedFields.add("educationProgram");
        if (changedFields.isEmpty()) {
            return AdminAcademicUnitResponse.from(current);
        }

        Unit updated = new Unit(key, current.role(), current.number(), name, faculty, program, current.archivedAt());
        units.updateMetadata(updated);
        audit.record(actorId, RESOURCE, key, "UPDATE", changedFields);
        return AdminAcademicUnitResponse.from(updated);
    }

    @Transactional
    public AdminAcademicUnitResponse setArchived(UUID actorId, String key, boolean archive) {
        Unit current = findForUpdate(key);
        if (archive == (current.archivedAt() != null)) {
            return AdminAcademicUnitResponse.from(current);
        }
        Instant archivedAt = archive ? clock.instant() : null;
        units.updateArchivedAt(key, archivedAt);
        audit.record(actorId, RESOURCE, key, archive ? "ARCHIVE" : "RESTORE", List.of("archivedAt"));
        return AdminAcademicUnitResponse.from(new Unit(key, current.role(), current.number(), current.name(),
                current.facultyName(), current.educationProgram(), archivedAt));
    }

    private Unit findForUpdate(String key) {
        return units.findForUpdate(key).orElseThrow(() -> new AppException(ErrorCode.ACADEMIC_UNIT_NOT_FOUND));
    }

    private static void requireCatalogRole(Role role) {
        if (role != Role.ROLE_STUDENT && role != Role.ROLE_LECTURER) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Vai trò danh mục không hợp lệ");
        }
    }

    private static void requireRoleFields(Role role, String faculty, String program) {
        if (role == Role.ROLE_STUDENT && (faculty == null || program == null)) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Ngành sinh viên cần có khoa phụ trách và hệ đào tạo");
        }
        if (role == Role.ROLE_LECTURER && (faculty != null || program != null)) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Danh mục giảng viên chỉ có tên đơn vị");
        }
    }

    private static String requiredText(String text, String field) {
        if (text == null) {
            throw new AppException(ErrorCode.INVALID_INPUT, field + " là thông tin bắt buộc");
        }
        String normalized = Normalizer.normalize(text.strip(), Normalizer.Form.NFC);
        if (normalized.isBlank() || normalized.codePointCount(0, normalized.length()) > 100
                || normalized.indexOf('\0') >= 0) {
            throw new AppException(ErrorCode.INVALID_INPUT, field + " phải có từ 1 đến 100 ký tự hợp lệ");
        }
        return normalized;
    }

    private static String educationProgram(String input) {
        String program = requiredText(input, "Hệ đào tạo");
        if (!EDUCATION_PROGRAMS.contains(program)) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Hệ đào tạo không hợp lệ");
        }
        return program;
    }
}
