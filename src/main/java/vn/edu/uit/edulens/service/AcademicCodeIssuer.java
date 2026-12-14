package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.dto.response.AcademicUnitResponse;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.AcademicUnitRepository;
import vn.edu.uit.edulens.repository.AcademicUnitRepository.Unit;

import java.time.Instant;
import java.util.List;
import java.util.Locale;

@Service
@RequiredArgsConstructor
public class AcademicCodeIssuer {
    private final JdbcTemplate jdbc;
    private final AcademicUnitRepository units;

    public List<AcademicUnitResponse> list(Role role) {
        if (role != Role.ROLE_STUDENT && role != Role.ROLE_LECTURER) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        return units.findActive(role).stream().map(AcademicCodeIssuer::toPublicUnit).toList();
    }

    public AcademicUnitResponse requireUnit(Role role, String key) {
        return toPublicUnit(loadUnit(role, key, false));
    }

    private Unit loadUnit(Role role, String key, boolean lockForIssue) {
        return units.findActive(role, key, lockForIssue).orElseThrow(() -> new AppException(ErrorCode.INVALID_INPUT,
                "Vui lòng chọn ngành hoặc đơn vị phù hợp với vai trò và gửi lại yêu cầu đăng ký"));
    }

    private static AcademicUnitResponse toPublicUnit(Unit unit) {
        return new AcademicUnitResponse(unit.key(), unit.code(), unit.name(), unit.facultyName());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void issue(User user, String unitKey, Instant issuedAt) {
        Role role = user.getRole();
        Unit unit = loadUnit(role, unitKey, true);
        int year = issuedAt.atZone(ScheduleService.SCHOOL_ZONE).getYear();
        var ordinals = jdbc.queryForList("""
                INSERT INTO academic_code_counters (role, issue_year, unit_key, last_ordinal)
                VALUES (?, ?, ?, 0)
                ON CONFLICT (role, issue_year, unit_key) DO UPDATE
                SET last_ordinal = academic_code_counters.last_ordinal + 1
                WHERE academic_code_counters.last_ordinal < 999
                RETURNING last_ordinal
                """, Integer.class, role.name(), year, unit.key());
        if (ordinals.isEmpty()) {
            throw new AppException(ErrorCode.ACADEMIC_CODE_EXHAUSTED);
        }
        boolean student = role == Role.ROLE_STUDENT;
        String code = String.format(Locale.ROOT, "%s%02d%s%03d", student ? "SV" : "GV",
                year % 100, unit.code(), ordinals.getFirst());
        if (student) {
            user.setStudentId(code);
            user.setEducationProgram(unit.educationProgram());
        } else {
            user.setLecturerId(code);
        }
        user.setAcademicUnitKey(unit.key());
        user.setAcademicIssueYear(year);
        user.setFaculty(student ? unit.facultyName() : unit.name());
    }
}
