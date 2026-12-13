package vn.edu.uit.edulens.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.core.io.Resource;
import org.springframework.mock.web.MockMultipartFile;
import vn.edu.uit.edulens.dto.response.FileUploadResponse;
import vn.edu.uit.edulens.entity.StoredFile;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;

import vn.edu.uit.edulens.repository.StoredFileRepository;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class StorageServiceTest {

    private StorageService storageService;
    private StoredFileRepository storedFiles;

    @TempDir
    Path tempDir;

    @BeforeEach
    void setUp() {
        storedFiles = mock(StoredFileRepository.class);
        storageService = new StorageService(storedFiles, tempDir.toString());
    }

    @Test
    void rejectsNonImageAvatarAndUnknownFolder() {
        MockMultipartFile disguised = new MockMultipartFile(
                "file", "avatar.png", "image/png", "%PDF-1.7".getBytes());
        assertEquals(ErrorCode.INVALID_FILE_TYPE, assertThrows(AppException.class,
                () -> storageService.uploadFile(disguised, "avatars", UUID.randomUUID())).getErrorCode());

        MockMultipartFile document = new MockMultipartFile(
                "file", "exam.pdf", "application/pdf", "%PDF-1.7".getBytes());
        assertEquals(ErrorCode.INVALID_INPUT, assertThrows(AppException.class,
                () -> storageService.uploadFile(document, "other", UUID.randomUUID())).getErrorCode());
    }

    @Test
    void uploadReturnsRelativeUrlAndPersistsOwner() throws IOException {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "lecture-notes.pdf",
                "application/pdf",
                "Sample PDF content".getBytes()
        );

        UUID uploaderId = UUID.randomUUID();
        FileUploadResponse response = storageService.uploadFile(file, " MATERIALS ", uploaderId);

        assertNotNull(response);
        assertNotNull(response.getFileName());
        assertEquals("lecture-notes.pdf", response.getFileName());
        String storageName = response.getFileUrl().substring(response.getFileUrl().lastIndexOf('/') + 1);
        assertTrue(response.getFileUrl().startsWith("/api/v1/storage/files/materials/"));
        assertEquals("application/pdf", response.getFileType());
        assertEquals("Sample PDF content".length(), response.getFileSize());

        var metadata = ArgumentCaptor.forClass(StoredFile.class);
        verify(storedFiles).saveAndFlush(metadata.capture());
        assertEquals("materials/" + storageName, metadata.getValue().getStorageKey());
        assertEquals(uploaderId, metadata.getValue().getUploadedBy());
        assertEquals("lecture-notes.pdf", metadata.getValue().getOriginalFilename());
        assertEquals("application/pdf", metadata.getValue().getContentType());
        assertEquals(response.getFileSize(), metadata.getValue().getSizeBytes());
        assertNotNull(metadata.getValue().getCreatedAt());
        assertNull(metadata.getValue().getFirstAttachedAt());

        // Test loading back the saved file
        Resource resource = storageService.loadFileAsResource("materials", storageName);
        assertTrue(resource.exists());
        assertTrue(resource.isReadable());
    }

    @Test
    @DisplayName("uploadFile: Hỗ trợ các định dạng Office (.ppt, .xls), nén (.rar) và ảnh (.bin fallback từ Android)")
    void uploadFile_OfficeArchiveAndAndroidFallback_Success() throws IOException {
        UUID uploaderId = UUID.randomUUID();

        MockMultipartFile pptFile = new MockMultipartFile(
                "file",
                "slides.ppt",
                "application/vnd.ms-powerpoint",
                "PPT content".getBytes()
        );
        FileUploadResponse pptResp = storageService.uploadFile(pptFile, null, uploaderId);
        assertTrue(pptResp.getFileName().endsWith(".ppt"));
        assertTrue(pptResp.getFileUrl().startsWith("/api/v1/storage/files/materials/"));

        MockMultipartFile rarFile = new MockMultipartFile(
                "file",
                "homework.rar",
                "application/x-rar-compressed",
                "RAR content".getBytes()
        );
        FileUploadResponse rarResp = storageService.uploadFile(rarFile, "assignments", uploaderId);
        assertTrue(rarResp.getFileName().endsWith(".rar"));

        ByteArrayOutputStream image = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "jpeg", image));
        MockMultipartFile androidPhotoPickerFile = new MockMultipartFile(
                "file",
                "tep_tin_chon.bin",
                "image/jpeg",
                image.toByteArray()
        );
        FileUploadResponse avatarResp = storageService.uploadFile(androidPhotoPickerFile, "avatars", uploaderId);
        assertEquals("tep_tin_chon.bin", avatarResp.getFileName());
        assertTrue(avatarResp.getFileUrl().endsWith(".jpg"));
        assertEquals("image/jpeg", avatarResp.getFileType());
    }

    @Test
    void failedUploadLeavesNoReadableFile() throws IOException {
        when(storedFiles.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("metadata write failed"));
        MockMultipartFile file = new MockMultipartFile(
                "file", "diagram.pdf", "application/pdf", new byte[]{1, 2, 3, 4});

        assertEquals(ErrorCode.FILE_UPLOAD_FAILED, assertThrows(AppException.class,
                () -> storageService.uploadFile(file, "materials", UUID.randomUUID())).getErrorCode());
        try (var entries = Files.list(tempDir.resolve("materials"))) {
            assertEquals(0, entries.count());
        }
    }

    @Test
    @DisplayName("uploadFile: Tệp trống hoặc null ném INVALID_INPUT")
    void uploadFile_EmptyFile_ThrowsInvalidInput() {
        MockMultipartFile emptyFile = new MockMultipartFile(
                "file",
                "empty.pdf",
                "application/pdf",
                new byte[0]
        );

        AppException ex = assertThrows(AppException.class, () ->
                storageService.uploadFile(emptyFile, "materials", UUID.randomUUID()));
        assertEquals(ErrorCode.INVALID_INPUT, ex.getErrorCode());

        AppException exNull = assertThrows(AppException.class, () ->
                storageService.uploadFile(null, "materials", UUID.randomUUID()));
        assertEquals(ErrorCode.INVALID_INPUT, exNull.getErrorCode());
    }

    @Test
    @DisplayName("uploadFile: Định dạng tệp không được hỗ trợ (.exe, .sh) ném INVALID_FILE_TYPE")
    void uploadFile_InvalidExtension_ThrowsInvalidFileType() {
        MockMultipartFile exeFile = new MockMultipartFile(
                "file",
                "trojan.exe",
                "application/x-msdownload",
                "danger".getBytes()
        );

        AppException ex = assertThrows(AppException.class, () ->
                storageService.uploadFile(exeFile, "materials", UUID.randomUUID()));
        assertEquals(ErrorCode.INVALID_FILE_TYPE, ex.getErrorCode());

        MockMultipartFile shFile = new MockMultipartFile(
                "file",
                "script.sh",
                "application/x-sh",
                "echo hello".getBytes()
        );

        AppException exSh = assertThrows(AppException.class, () ->
                storageService.uploadFile(shFile, "materials", UUID.randomUUID()));
        assertEquals(ErrorCode.INVALID_FILE_TYPE, exSh.getErrorCode());
    }

    @Test
    @DisplayName("uploadFile: Kích thước tệp vượt quá 25MB ném FILE_TOO_LARGE")
    void uploadFile_TooLarge_ThrowsFileTooLarge() {
        MockMultipartFile largeFile = new MockMultipartFile(
                "file",
                "large-doc.pdf",
                "application/pdf",
                new byte[1]
        ) {
            @Override
            public long getSize() {
                return 26L * 1024 * 1024;
            }
        };

        AppException ex = assertThrows(AppException.class, () ->
                storageService.uploadFile(largeFile, "materials", UUID.randomUUID()));
        assertEquals(ErrorCode.FILE_TOO_LARGE, ex.getErrorCode());
    }

    @Test
    @DisplayName("loadFileAsResource: Ngăn chặn tấn công Path Traversal")
    void loadFileAsResource_PathTraversal_ThrowsInvalidInput() {
        AppException ex = assertThrows(AppException.class, () ->
                storageService.loadFileAsResource("materials", "../../../etc/passwd"));
        assertEquals(ErrorCode.INVALID_INPUT, ex.getErrorCode());
    }

    @Test
    @DisplayName("loadFileAsResource: Tệp không tồn tại ném FILE_NOT_FOUND")
    void loadFileAsResource_NotFound_ThrowsFileNotFound() {
        AppException ex = assertThrows(AppException.class, () ->
                storageService.loadFileAsResource("materials", "non-existent-file.pdf"));
        assertEquals(ErrorCode.FILE_NOT_FOUND, ex.getErrorCode());
    }
}
