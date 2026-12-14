package vn.edu.uit.edulens.service;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import vn.edu.uit.edulens.dto.response.admin.AdminMaterialCategory;
import vn.edu.uit.edulens.dto.response.admin.AdminMaterialItem;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.Material;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.entity.enums.UserStatus;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.AssignmentRepository;
import vn.edu.uit.edulens.repository.AttendanceRecordRepository;
import vn.edu.uit.edulens.repository.AttendanceSessionRepository;
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.MaterialRepository;
import vn.edu.uit.edulens.repository.SubmissionRepository;
import vn.edu.uit.edulens.repository.UserRepository;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AdminExportServiceTest {

    private final UserRepository users = mock(UserRepository.class);
    private final CourseClassRepository classes = mock(CourseClassRepository.class);
    private final ClassMemberRepository members = mock(ClassMemberRepository.class);
    private final AttendanceSessionRepository sessions = mock(AttendanceSessionRepository.class);
    private final AttendanceRecordRepository records = mock(AttendanceRecordRepository.class);
    private final AssignmentRepository assignments = mock(AssignmentRepository.class);
    private final MaterialRepository materials = mock(MaterialRepository.class);
    private final SubmissionRepository submissions = mock(SubmissionRepository.class);
    private final AttendanceService attendanceService = mock(AttendanceService.class);
    private final AdminUrlValidator urlValidator = new AdminUrlValidator("https://api.uniclass.example");
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-30T14:15:00Z"), ZoneId.of("Asia/Ho_Chi_Minh"));

    private final AdminUserService userService = new AdminUserService(users, members, classes, mock(AdminAuditService.class), java.time.Clock.systemUTC());
    private final AdminClassQueryService classQueryService = new AdminClassQueryService(classes, members, null, assignments, materials, sessions, null, records, clock);
    private final AdminAttendanceService attendanceServiceAdmin = new AdminAttendanceService(classes, sessions, records, members, attendanceService, clock);
    private final AdminAcademicsService academicsService = new AdminAcademicsService(classes, members, assignments, materials, submissions, urlValidator, clock);

    private final AdminExportService service = new AdminExportService(
            users, classes, members, sessions, assignments, materials,
            userService, classQueryService, attendanceServiceAdmin, academicsService, clock, 10_000
    );

    @Test
    void exportUsersRejectsRoleAdminAndUsesVnTimestampFilename() {
        AppException ex = assertThrows(AppException.class, () -> service.exportUsers(null, Role.ROLE_ADMIN, null));
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT);

        User student = User.builder()
                .id(UUID.randomUUID())
                .fullName("Nguyễn An")
                .email("an@uit.vn")
                .studentId("00123456")
                .role(Role.ROLE_STUDENT)
                .status(UserStatus.ACTIVE)
                .build();
        when(users.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(student)));

        AdminExportService.ExportCsvPayload payload = service.exportUsers(null, null, null);
        assertThat(payload.fileName()).isEqualTo("uniclass-users-20261130-2115.csv");
        assertThat(payload.rowCount()).isEqualTo(1);
        String body = new String(payload.bytes(), 3, payload.bytes().length - 3, StandardCharsets.UTF_8);
        assertThat(body).contains("00123456");
    }

    @Test
    void rejectsWhenMatchingRowCountExceedsMaxExportRows() {
        AdminExportService cappedService = new AdminExportService(
                users, classes, members, sessions, assignments, materials,
                userService, classQueryService, attendanceServiceAdmin, academicsService, clock, 2
        );
        when(classes.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(
                        CourseClass.builder().id(UUID.randomUUID()).code("C1").name("N1").semester("HK1").status(ClassStatus.ACTIVE).build(),
                        CourseClass.builder().id(UUID.randomUUID()).code("C2").name("N2").semester("HK1").status(ClassStatus.ACTIVE).build()
                ), Pageable.ofSize(2), 3));

        AppException ex = assertThrows(AppException.class, () -> cappedService.exportClasses(null, null, null));
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT);
        assertThat(ex.getMessage()).contains("10.000");
    }

    @Test
    void exportMaterialsWritesSafeDownloadUrlForFileAndNeutralizedContentForAnnouncements() {
        CourseClass cls = CourseClass.builder()
                .id(UUID.randomUUID()).code("NT118").name("Android").semester("HK1")
                .lecturer(User.builder().id(UUID.randomUUID()).fullName("GV Hùng").build())
                .status(ClassStatus.ACTIVE)
                .build();
        Material unsafeFile = Material.builder()
                .id(UUID.randomUUID()).courseClass(cls).title("Tệp lỗi")
                .fileUrl("javascript:alert(1)").fileType("PDF")
                .createdAt(Instant.parse("2026-11-30T10:00:00Z")).build();
        Material announcement = Material.builder()
                .id(UUID.randomUUID()).courseClass(cls).title("Thông báo")
                .fileUrl("=CMD('calc')").fileType("ANNOUNCEMENT")
                .createdAt(Instant.parse("2026-11-30T09:00:00Z")).build();

        when(materials.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(unsafeFile, announcement)));

        AdminExportService.ExportCsvPayload payload = service.exportMaterials(null, null, null, null);
        String body = new String(payload.bytes(), 3, payload.bytes().length - 3, StandardCharsets.UTF_8);

        assertThat(body).contains("Tệp lỗi,Tệp học liệu,PDF,30/11/2026 17:00,\r\n");
        assertThat(body).contains("Thông báo,Thông báo,ANNOUNCEMENT,30/11/2026 16:00,'=CMD('calc')\r\n");
    }
}
