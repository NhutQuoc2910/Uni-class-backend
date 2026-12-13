package vn.edu.uit.edulens.controller;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import vn.edu.uit.edulens.config.SecurityConfig;
import vn.edu.uit.edulens.dto.response.FileUploadResponse;
import vn.edu.uit.edulens.entity.StoredFile;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.entity.enums.UserStatus;
import vn.edu.uit.edulens.security.CustomUserDetails;
import vn.edu.uit.edulens.security.CustomUserDetailsService;
import vn.edu.uit.edulens.security.JwtAuthenticationFilter;
import vn.edu.uit.edulens.security.JwtTokenProvider;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.service.FileAccessService;
import vn.edu.uit.edulens.service.StorageService;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = StorageController.class)
@Import({SecurityConfig.class, JwtAuthenticationFilter.class})
@ActiveProfiles("test")
public class StorageControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private StorageService storageService;

    @MockBean
    private FileAccessService fileAccess;

    @MockBean
    private JwtTokenProvider jwtTokenProvider;

    @MockBean
    private CustomUserDetailsService customUserDetailsService;

    @Test
    void privateFileRequiresAuthentication() throws Exception {
        mockMvc.perform(get("/api/v1/storage/files/materials/sample.pdf"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(40100));
    }

    @Test
    void privateFileUsesPersistedMimeAndCannotBeCached() throws Exception {
        byte[] bytes = "test pdf content".getBytes();
        CustomUserDetails principal = lecturer();
        StoredFile stored = new StoredFile("materials/sample.pdf", principal.getId(),
                "application/pdf", bytes.length, Instant.now(), Instant.now());
        when(fileAccess.requireDownload("materials", "sample.pdf", principal))
                .thenReturn(new FileAccessService.Download(stored, false));
        when(storageService.loadFileAsResource("materials", "sample.pdf"))
                .thenReturn(new ByteArrayResource(bytes));

        mockMvc.perform(get("/api/v1/storage/files/materials/sample.pdf").with(user(principal)))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", "inline; filename=\"sample.pdf\""))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Cache-Control", "private, no-store"))
                .andExpect(content().contentType("application/pdf"))
                .andExpect(content().bytes(bytes));
    }

    @Test
    void publicAvatarUsesNeutralFilenameEvenForAnExistingUrl() throws Exception {
        byte[] bytes = {1, 2, 3};
        String storedName = "3f46da04-profile-fixture.png";
        StoredFile stored = new StoredFile("avatars/" + storedName, UUID.randomUUID(),
                "image/png", bytes.length, Instant.now(), Instant.now(), "Ảnh hồ sơ riêng.png");
        when(fileAccess.requireDownload("avatars", storedName, null))
                .thenReturn(new FileAccessService.Download(stored, true));
        when(storageService.loadFileAsResource("avatars", storedName))
                .thenReturn(new ByteArrayResource(bytes));

        mockMvc.perform(get("/api/v1/storage/files/avatars/" + storedName))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"avatar.png\""))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(content().contentType("image/png"))
                .andExpect(content().bytes(bytes));
    }

    @Test
    void privateFileUsesOriginalAsciiFilename() throws Exception {
        assertOriginalFilename("Lecture notes.pdf", false);
    }

    @Test
    void privateFileUsesOriginalUnicodeFilename() throws Exception {
        assertOriginalFilename("Bài giảng tiếng Việt.pdf", true);
    }

    private void assertOriginalFilename(String originalFilename, boolean unicode) throws Exception {
        byte[] bytes = "test pdf content".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        CustomUserDetails principal = lecturer();
        String storedName = "12345-sanitized.pdf";
        StoredFile stored = new StoredFile("materials/" + storedName, principal.getId(),
                "application/pdf", bytes.length, Instant.now(), Instant.now(), originalFilename);
        when(fileAccess.requireDownload("materials", storedName, principal))
                .thenReturn(new FileAccessService.Download(stored, false));
        when(storageService.loadFileAsResource("materials", storedName))
                .thenReturn(new ByteArrayResource(bytes));

        mockMvc.perform(get("/api/v1/storage/files/materials/" + storedName).with(user(principal)))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "private, no-store"))
                .andExpect(content().contentType("application/pdf"))
                .andExpect(content().bytes(bytes))
                .andExpect(result -> {
                    String headerValue = result.getResponse().getHeader(HttpHeaders.CONTENT_DISPOSITION);
                    ContentDisposition disposition = ContentDisposition.parse(headerValue);
                    assertEquals("inline", disposition.getType());
                    assertEquals(originalFilename, disposition.getFilename());
                    if (unicode) {
                        org.junit.jupiter.api.Assertions.assertTrue(headerValue.contains("filename*=UTF-8''"));
                    } else {
                        assertEquals("inline; filename=\"" + originalFilename + "\"", headerValue);
                    }
                });
    }

    @Test
    void deniesInvalidBearerTokenForPrivateFile() throws Exception {
        when(jwtTokenProvider.validateToken("expired")).thenReturn(false);

        mockMvc.perform(get("/api/v1/storage/files/materials/sample.pdf")
                        .header("Authorization", "Bearer expired"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void missingFileReturnsNotFound() throws Exception {
        CustomUserDetails principal = lecturer();
        when(fileAccess.requireDownload("materials", "missing.pdf", principal))
                .thenThrow(new AppException(ErrorCode.FILE_NOT_FOUND));

        mockMvc.perform(get("/api/v1/storage/files/materials/missing.pdf").with(user(principal)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(40409));
    }

    @Test
    @DisplayName("POST /api/v1/storage/upload chưa đăng nhập trả về 401 Unauthorized")
    void uploadFile_Unauthenticated_ReturnsUnauthorized() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "test.pdf",
                "application/pdf",
                "test content".getBytes()
        );

        mockMvc.perform(multipart("/api/v1/storage/upload").file(file))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(40100));
    }

    @Test
    @DisplayName("POST /api/v1/storage/upload đã đăng nhập trả về 200 kèm FileUploadResponse")
    void uploadFile_Authenticated_Success() throws Exception {
        CustomUserDetails userDetails = lecturer();

        FileUploadResponse uploadResponse = FileUploadResponse.builder()
                .fileName("abc-test.pdf")
                .fileUrl("/api/v1/storage/files/materials/abc-test.pdf")
                .fileType("application/pdf")
                .fileSize(12)
                .build();

        when(storageService.uploadFile(any(), eq("materials"), eq(userDetails.getId())))
                .thenReturn(uploadResponse);

        MockMultipartFile file = new MockMultipartFile(
                "file",
                "test.pdf",
                "application/pdf",
                "test content".getBytes()
        );

        mockMvc.perform(multipart("/api/v1/storage/upload")
                        .file(file)
                        .param("folder", "materials")
                        .with(user(userDetails)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.fileName").value("abc-test.pdf"))
                .andExpect(jsonPath("$.data.fileUrl").value("/api/v1/storage/files/materials/abc-test.pdf"))
                .andExpect(jsonPath("$.data.fileType").value("application/pdf"))
                .andExpect(jsonPath("$.data.fileSize").value(12));
    }
    private static CustomUserDetails lecturer() {
        return new CustomUserDetails(User.builder()
                .id(UUID.randomUUID())
                .email("lecturer@uit.edu.vn")
                .role(Role.ROLE_LECTURER)
                .status(UserStatus.ACTIVE)
                .build());
    }

}
