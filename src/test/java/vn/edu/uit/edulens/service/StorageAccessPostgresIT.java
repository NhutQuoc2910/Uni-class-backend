package vn.edu.uit.edulens.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;
import vn.edu.uit.edulens.entity.Assignment;
import vn.edu.uit.edulens.entity.ClassMember;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.ClassStatus;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.repository.AssignmentRepository;
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import vn.edu.uit.edulens.repository.CourseClassRepository;
import vn.edu.uit.edulens.repository.StoredFileRepository;
import vn.edu.uit.edulens.repository.SubmissionRepository;
import vn.edu.uit.edulens.repository.UserRepository;
import vn.edu.uit.edulens.security.CustomUserDetails;

import javax.imageio.ImageIO;
import vn.edu.uit.edulens.repository.SemesterRepository;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.flyway.enabled=false",

        "app.demo.seed-enabled=false",
        "storage.trusted-origins=https://api.uniclass.example"
})
@AutoConfigureMockMvc
class StorageAccessPostgresIT {

    @TempDir private static Path uploads;

    @Autowired private SemesterRepository semesters;
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private UserRepository users;
    @Autowired private AcademicCodeIssuer academicCodes;
    @Autowired private CourseClassRepository classes;
    @Autowired private ClassMemberRepository members;
    @Autowired private AssignmentRepository assignments;
    @Autowired private SubmissionRepository submissions;
    @Autowired private StoredFileRepository storedFiles;
    @Autowired private StorageService storage;
    @Autowired private TransactionTemplate transactions;

    private User lecturer;
    private User otherLecturer;
    private User student;
    private User classmate;
    private User admin;
    private CourseClass course;
    private Assignment assignment;

    @DynamicPropertySource
    static void useDisposableDatabase(DynamicPropertyRegistry registry) {
        String url = System.getenv("ADMIN_TEST_DB_URL");
        if (url == null || !url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/uniclass_admin_test")) {
            throw new IllegalStateException("Use the disposable localhost database uniclass_admin_test");
        }
        registry.add("app.lifecycle.scheduler-enabled", () -> false);
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", () -> System.getenv("ADMIN_TEST_DB_USERNAME"));
        registry.add("spring.datasource.password", () -> System.getenv("ADMIN_TEST_DB_PASSWORD"));
        registry.add("storage.local-dir", uploads::toString);
    }

    @BeforeEach
    void createClass() {
        lecturer = createUser(Role.ROLE_LECTURER);
        otherLecturer = createUser(Role.ROLE_LECTURER);
        student = createUser(Role.ROLE_STUDENT);
        classmate = createUser(Role.ROLE_STUDENT);
        admin = createUser(Role.ROLE_ADMIN);
        course = classes.save(CourseClass.builder().lecturer(lecturer).code("NT118")
                .name("Mobile programming").semester("2026-2027 HK1").academicSemester(SemesterTestFixtures.ensure(semesters, "2026-2027 HK1"))
                .inviteCode(UUID.randomUUID().toString().substring(0, 16)).build());
        for (User member : new User[]{student, classmate}) {
            members.save(ClassMember.builder().courseClass(course).student(member).build());
        }
        assignment = assignments.save(Assignment.builder().courseClass(course)
                .title("Lab 1").deadline(Instant.parse("2099-12-31T12:00:00Z")).build());
    }

    @Test
    void cannotAttachFileOwnedByAnotherUser() throws Exception {
        String anotherUsersFile = upload(otherLecturer, "materials", pdf());
        material(lecturer, anotherUsersFile, "PDF").andExpect(status().isForbidden());
        material(otherLecturer, anotherUsersFile, "PDF").andExpect(status().isForbidden());

        String wrongFolder = upload(lecturer, "assignments", pdf());
        material(lecturer, wrongFolder, "PDF").andExpect(status().isBadRequest());

        String owned = upload(lecturer, "materials", pdf());
        material(lecturer, "https://api.uniclass.example:443" + owned, "PDF")
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.fileUrl").value(owned));
        download(owned, student).andExpect(status().isOk());
        download(owned, otherLecturer).andExpect(status().isForbidden());
        material(lecturer, owned, "PDF").andExpect(status().isForbidden());
    }

    @Test
    void cannotReadAnotherStudentsSubmission() throws Exception {
        String file = upload(student, "assignments", pdf());
        submit(student, file).andExpect(status().isOk()).andExpect(jsonPath("$.data.submittedFileUrl").value(file));
        submit(student, file).andExpect(status().isOk());

        mvc.perform(get(file)).andExpect(status().isUnauthorized());
        download(file, classmate).andExpect(status().isForbidden());
        download(file, otherLecturer).andExpect(status().isForbidden());
        download(file, lecturer).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "private, no-store"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));
        download(file, admin).andExpect(status().isOk());

        String replacement = upload(student, "submissions", pdf());
        submit(student, replacement).andExpect(status().isOk());
        download(file, student).andExpect(status().isForbidden());
        download(file, lecturer).andExpect(status().isForbidden());
        download(replacement, student).andExpect(status().isOk());
    }

    @Test
    void revokesPreviouslyReadableSubmissionOnRemovalAndKeepsArchivedReads() throws Exception {
        String file = upload(student, "submissions", pdf());
        submit(student, file).andExpect(status().isOk());
        String classUrl = "/api/v1/classes/" + course.getId();
        String assignmentUrl = "/api/v1/assignments/" + assignment.getId();
        course.setStatus(ClassStatus.ARCHIVED);
        classes.save(course);

        mvc.perform(get(classUrl).with(user(principal(student)))).andExpect(status().isOk());
        mvc.perform(get(classUrl + "/grades").with(user(principal(student)))).andExpect(status().isOk());
        mvc.perform(get(assignmentUrl).with(user(principal(student)))).andExpect(status().isOk());
        download(file, student).andExpect(status().isOk());
        submit(student, file).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(40015));

        String adminClassUrl = "/api/v1/admin/classes/" + course.getId();
        String memberUrl = adminClassUrl + "/members/" + student.getId();
        var adminRequest = user("admin").roles("ADMIN");
        mvc.perform(delete(memberUrl).with(adminRequest))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(40015));
        mvc.perform(put(adminClassUrl + "/restore").with(adminRequest)).andExpect(status().isOk());
        mvc.perform(delete(memberUrl).with(adminRequest)).andExpect(status().isOk());

        mvc.perform(get("/api/v1/classes").with(user(principal(student))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").isEmpty());
        mvc.perform(get(classUrl).with(user(principal(student)))).andExpect(status().isForbidden());
        mvc.perform(get(classUrl + "/grades").with(user(principal(student)))).andExpect(status().isForbidden());
        mvc.perform(get(assignmentUrl).with(user(principal(student)))).andExpect(status().isForbidden());
        submit(student, file).andExpect(status().isForbidden());
        download(file, student).andExpect(status().isForbidden());
        download(file, lecturer).andExpect(status().isOk());
        download(file, admin).andExpect(status().isOk());
        mvc.perform(get(assignmentUrl + "/submissions").with(user(principal(otherLecturer))))
                .andExpect(status().isForbidden());
        mvc.perform(get(assignmentUrl + "/submissions").with(user(principal(lecturer))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.submissions[?(@.studentId == '" + student.getId() + "')].fileUrl")
                        .value(org.hamcrest.Matchers.contains(file)));
        assertThat(submissions.findByAssignmentIdAndStudentId(assignment.getId(), student.getId())).isPresent();
    }

    @Test
    void lecturerCannotCreateSubmissionGradeForSomeoneOutsideTheClass() throws Exception {
        User outsider = createUser(Role.ROLE_STUDENT);
        String url = "/api/v1/assignments/" + assignment.getId() + "/submissions/" + outsider.getId() + "/grade";

        mvc.perform(put(url).with(user(principal(lecturer)))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"score\":8}"))
                .andExpect(status().isForbidden());

        assertThat(submissions.findByAssignmentIdAndStudentId(assignment.getId(), outsider.getId())).isEmpty();
    }

    @Test
    void onlyLinkedAvatarIsPublic() throws Exception {
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "png", bytes);
        String avatar = upload(student, "avatars",
                new MockMultipartFile("file", "profile-fixture.bin", "application/octet-stream", bytes.toByteArray()));
        String avatarKey = avatar.substring(avatar.lastIndexOf('/') + 1);
        assertThat(avatarKey).matches("[0-9a-f-]{36}[.]png");

        mvc.perform(get(avatar)).andExpect(status().isUnauthorized());
        download(avatar, student).andExpect(status().isOk());
        updateAvatar(classmate, avatar).andExpect(status().isForbidden());
        updateAvatar(student, avatar).andExpect(status().isOk());
        updateAvatar(student, avatar).andExpect(status().isOk());

        mvc.perform(get(avatar)).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"avatar.png\""))
                .andExpect(content().contentType("image/png"))
                .andExpect(content().bytes(bytes.toByteArray()))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));
        updateAvatar(student, "").andExpect(status().isOk());
        mvc.perform(get(avatar)).andExpect(status().isUnauthorized());
        download(avatar, student).andExpect(status().isForbidden());
    }

    @Test
    void announcementTextIsNotParsedAsFileUrl() throws Exception {
        String unlinked = upload(lecturer, "materials", pdf());

        for (String type : new String[]{"ANNOUNCEMENT", "URGENT_ANNOUNCEMENT"}) {
            material(lecturer, unlinked, type)
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.fileUrl").value(unlinked));
        }
        download(unlinked, student).andExpect(status().isForbidden());
        assertThat(storedFiles.findById(unlinked.substring(StoragePath.URL_PREFIX.length())).orElseThrow()
                .getFirstAttachedAt()).isNull();
        material(lecturer, unlinked, "PDF").andExpect(status().isOk());
        download(unlinked, student).andExpect(status().isOk());
    }

    @Test
    void transactionRollbackRemovesTheCompletedFile() {
        String fileName = transactions.execute(transaction -> {
            String url = storage.uploadFile(pdf(), "materials", lecturer.getId()).getFileUrl();
            String result = url.substring(url.lastIndexOf('/') + 1);
            assertThat(uploads.resolve("materials").resolve(result)).exists();
            transaction.setRollbackOnly();
            return result;
        });

        assertThat(storedFiles.findById("materials/" + fileName)).isEmpty();
        assertThat(uploads.resolve("materials").resolve(fileName)).doesNotExist();
    }

    private User createUser(Role role) {
        User fixture = User.builder().email(UUID.randomUUID() + "@example.test")
                .passwordHash("integration-only").fullName(role.name()).role(role).build();
        return transactions.execute(status -> {
            if (role != Role.ROLE_ADMIN) {
                String unit = role == Role.ROLE_STUDENT ? "major-information-systems" : "faculty-information-systems";
                academicCodes.issue(fixture, unit, Instant.parse("2091-01-01T00:00:00Z"));
            }
            return users.save(fixture);
        });
    }

    private String upload(User actor, String folder, MockMultipartFile file) throws Exception {
        var uploaded = mvc.perform(multipart("/api/v1/storage/upload").file(file).param("folder", folder)
                .with(user(principal(actor)))).andExpect(status().isOk()).andReturn();
        return mapper.readTree(uploaded.getResponse().getContentAsString()).at("/data/fileUrl").asText();
    }

    private ResultActions download(String path, User actor) throws Exception {
        return mvc.perform(get(path).with(user(principal(actor))));
    }

    private ResultActions material(User actor, String url, String type) throws Exception {
        return mvc.perform(post("/api/v1/classes/" + course.getId() + "/materials")
                .with(user(principal(actor))).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("title", "Test", "fileUrl", url, "fileType", type))));
    }

    private ResultActions submit(User actor, String url) throws Exception {
        return mvc.perform(post("/api/v1/assignments/" + assignment.getId() + "/submit")
                .with(user(principal(actor))).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("fileUrl", url))));
    }

    private ResultActions updateAvatar(User actor, String url) throws Exception {
        return mvc.perform(put("/api/v1/users/me").with(user(principal(actor)))
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("avatarUrl", url))));
    }

    private static CustomUserDetails principal(User user) {
        return new CustomUserDetails(user);
    }

    private static MockMultipartFile pdf() {
        return new MockMultipartFile("file", "sample.pdf", "application/pdf", "%PDF-1.7".getBytes());
    }
}
