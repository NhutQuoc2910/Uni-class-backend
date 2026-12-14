package vn.edu.uit.edulens.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.uit.edulens.dto.response.admin.AdminAssignmentStatus;
import vn.edu.uit.edulens.dto.response.admin.AdminMaterialCategory;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.entity.enums.SessionStatus;
import vn.edu.uit.edulens.entity.enums.AdminUserLifecycleStatus;
import vn.edu.uit.edulens.entity.enums.UserStatus;
import vn.edu.uit.edulens.service.AdminExportService;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/exports")
@RequiredArgsConstructor
public class AdminExportController {

    private static final MediaType TEXT_CSV_UTF8 = new MediaType("text", "csv", StandardCharsets.UTF_8);

    private final AdminExportService exportService;

    @GetMapping("/users")
    public ResponseEntity<byte[]> exportUsers(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Role role,
            @RequestParam(required = false) UserStatus status,
            @RequestParam(required = false) AdminUserLifecycleStatus lifecycleStatus
    ) {
        return csvResponse(exportService.exportUsers(q, role, status, lifecycleStatus));
    }

    @GetMapping("/classes")
    public ResponseEntity<byte[]> exportClasses(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String semester,
            @RequestParam(required = false) UUID semesterId,
            @RequestParam(required = false) ClassStatus status
    ) {
        return csvResponse(exportService.exportClasses(q, semester, semesterId, status));
    }

    @GetMapping("/attendance-sessions")
    public ResponseEntity<byte[]> exportAttendanceSessions(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String semester,
            @RequestParam(required = false) UUID semesterId,
            @RequestParam(required = false) UUID classId,
            @RequestParam(required = false) SessionStatus status
    ) {
        return csvResponse(exportService.exportAttendanceSessions(q, semester, semesterId, classId, status));
    }

    @GetMapping("/attendance-alerts-classes")
    public ResponseEntity<byte[]> exportLowAttendanceClasses(
            @RequestParam(required = false) String semester,
            @RequestParam(required = false) UUID semesterId
    ) {
        return csvResponse(exportService.exportLowAttendanceClasses(semester, semesterId));
    }

    @GetMapping("/attendance-alerts-students")
    public ResponseEntity<byte[]> exportHighAbsenceStudents(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String semester,
            @RequestParam(required = false) UUID semesterId,
            @RequestParam(required = false) UUID classId
    ) {
        return csvResponse(exportService.exportHighAbsenceStudents(q, semester, semesterId, classId));
    }

    @GetMapping("/assignments")
    public ResponseEntity<byte[]> exportAssignments(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String semester,
            @RequestParam(required = false) UUID semesterId,
            @RequestParam(required = false) UUID classId,
            @RequestParam(required = false) AdminAssignmentStatus status,
            @RequestParam(required = false) Boolean hasUngraded
    ) {
        return csvResponse(exportService.exportAssignments(q, semester, semesterId, classId, status, hasUngraded));
    }

    @GetMapping("/materials")
    public ResponseEntity<byte[]> exportMaterials(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String semester,
            @RequestParam(required = false) UUID semesterId,
            @RequestParam(required = false) UUID classId,
            @RequestParam(required = false) AdminMaterialCategory category
    ) {
        return csvResponse(exportService.exportMaterials(q, semester, semesterId, classId, category));
    }

    private static ResponseEntity<byte[]> csvResponse(AdminExportService.ExportCsvPayload payload) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(TEXT_CSV_UTF8);
        headers.setContentDisposition(ContentDisposition.attachment().filename(payload.fileName()).build());
        headers.setCacheControl(CacheControl.noStore());
        headers.set("X-Content-Type-Options", "nosniff");
        headers.set("X-Export-Row-Count", String.valueOf(payload.rowCount()));
        return ResponseEntity.ok().headers(headers).body(payload.bytes());
    }
}
