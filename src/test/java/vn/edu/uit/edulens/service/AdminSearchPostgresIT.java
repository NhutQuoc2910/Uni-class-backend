package vn.edu.uit.edulens.service;

import vn.edu.uit.edulens.repository.SemesterRepository;

import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.dto.response.admin.AdminSearchItem;
import vn.edu.uit.edulens.repository.AdminSearchRepository;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {"spring.jpa.hibernate.ddl-auto=validate", "app.demo.seed-enabled=false"})
@Transactional
class AdminSearchPostgresIT {
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        AdminAcademicsAndExportPostgresIT.useDisposableDatabase(registry);
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired SemesterRepository semesters;
    @Autowired AdminSearchRepository search;

    @Test
    void ranksAcrossTypesAndSemestersWithoutSearchingPrivateContent() {
        UUID user = UUID.randomUUID();
        jdbc.update("""
                insert into users(id, full_name, email, lecturer_id, role, status, password_hash,
                                  created_at, updated_at, otp_failed_attempts, academic_issue_year, academic_unit_key)
                values (?, 'Điện An', 'dien@example.test', 'GV9203118', 'ROLE_LECTURER', 'ACTIVE', 'test', now(), now(), 0, 2092, 'faculty-information-systems')
                """, user);
        UUID course = UUID.randomUUID();
        String code = "SEARCH-" + course;
        jdbc.update("""
                insert into classes(id,lecturer_id,name,code,semester,semester_id,invite_code,status,created_at)
                values (?,?,'Điện tử',?,'HK2',?,'SEARCHTEST','ACTIVE',now())
                """, course, user, code, SemesterTestFixtures.ensure(semesters, "HK2").getId());
        jdbc.update("""
                insert into assignments(id,class_id,title,created_at,deadline)
                values(gen_random_uuid(),?,'Bài Điện',now(),now())
                """, course);
        for (String type : Set.of("pdf", " urgent_announcement ")) {
            jdbc.update("""
                    insert into materials(id,class_id,title,file_type,file_url,created_at)
                    values(gen_random_uuid(),?,'Điện 50%_lab',?,'unique-body-marker',now())
                    """, course, type);
        }
        jdbc.update("""
                insert into attendance_sessions(id,class_id,status,created_at,occurrence_key,scheduled_end_at)
                values(gen_random_uuid(),?,'OPEN',now(),'fixture/search',now() + interval '1 hour')
                """, course);
        assertThat(search.search(" dien ")).extracting(AdminSearchItem::type)
                .containsExactlyInAnyOrder(AdminSearchItem.Type.values());
        UUID student = UUID.randomUUID();
        jdbc.update("""
                insert into users(id, full_name, email, student_id, role, status, password_hash,
                                  created_at, updated_at, otp_failed_attempts, academic_issue_year, academic_unit_key)
                values (?, 'Sinh viên', 'sv@example.test', 'SV9206234', 'ROLE_STUDENT', 'ACTIVE', 'test', now(), now(), 0, 2092, 'major-information-systems')
                """, student);
        assertThat(search.search("sv9206234")).first().extracting(AdminSearchItem::id).isEqualTo(student);
        jdbc.update("""
                insert into classes(id,lecturer_id,name,code,semester,semester_id,invite_code,status,created_at)
                values (gen_random_uuid(),?,'Lớp học kỳ cũ',?,'HK1',?,'SEARCHHK1','ARCHIVED',now())
                """, user, code + ".1", SemesterTestFixtures.ensure(semesters, "HK1").getId());
        assertThat(search.search(code)).extracting(AdminSearchItem::subtitle)
                .contains(code + " · HK2", code + ".1 · HK1");
        assertThat(search.search("gv9203118")).first().extracting(AdminSearchItem::id).isEqualTo(user);
        assertThat(search.search("DIEN@example.test")).first().extracting(AdminSearchItem::id).isEqualTo(user);
        assertThat(search.search("%_")).hasSize(2);
        assertThat(search.search("unique-body-marker")).isEmpty();
        assertThat(search.search("admin@uit.edu.vn")).isEmpty();
        assertThat(search.search(" a ")).isEmpty();
        jdbc.update("""
                insert into attendance_sessions(id,class_id,status,created_at)
                select gen_random_uuid(),?,'CLOSED',now() - n * interval '1 hour' from generate_series(1,14) n
                """, course);
        var found = search.search(code.toLowerCase(java.util.Locale.ROOT));
        assertThat(found).hasSize(12).isEqualTo(search.search(code.toLowerCase(java.util.Locale.ROOT)));
        assertThat(found.getFirst().id()).isEqualTo(course);
        var sessions = found.stream().filter(item -> item.type() == AdminSearchItem.Type.SESSION)
                .map(AdminSearchItem::id).toList();
        assertThat(sessions).hasSize(7).containsExactlyElementsOf(jdbc.queryForList(
                "select id from attendance_sessions where class_id=? order by created_at desc limit ?",
                UUID.class, course, sessions.size()));
    }
}
