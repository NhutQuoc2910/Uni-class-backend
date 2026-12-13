package vn.edu.uit.edulens.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import vn.edu.uit.edulens.dto.response.ApiResponse;
import vn.edu.uit.edulens.dto.response.FileUploadResponse;
import vn.edu.uit.edulens.security.CustomUserDetails;
import vn.edu.uit.edulens.service.FileAccessService;
import vn.edu.uit.edulens.service.StorageService;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

@Tag(name = "Storage", description = "Các API lưu trữ, tải lên và truy xuất tệp tài liệu, bài tập")
@RestController
@RequestMapping("/api/v1/storage")
@RequiredArgsConstructor
public class StorageController {

    private final StorageService storageService;
    private final FileAccessService fileAccess;

    @Operation(summary = "Tải tệp lên hệ thống")
    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiResponse<FileUploadResponse>> uploadFile(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "folder", required = false, defaultValue = "materials") String folder,
            @AuthenticationPrincipal CustomUserDetails userDetails
    ) {
        UUID uploaderId = userDetails != null ? userDetails.getId() : null;
        FileUploadResponse response = storageService.uploadFile(file, folder, uploaderId);
        return ResponseEntity.ok(ApiResponse.success("Tải tệp lên thành công", response));
    }

    @Operation(summary = "Truy xuất hoặc tải tệp tài liệu từ hệ thống lưu trữ")
    @GetMapping("/files/{folder}/{fileName:.+}")
    public ResponseEntity<Resource> getFile(
            @PathVariable String folder,
            @PathVariable String fileName,
            @AuthenticationPrincipal CustomUserDetails userDetails
    ) {
        FileAccessService.Download download = fileAccess.requireDownload(folder, fileName, userDetails);
        Resource resource = storageService.loadFileAsResource(folder, fileName);

        MediaType contentType = MediaType.parseMediaType(download.file().getContentType());
        String downloadFilename = fileName;
        if (download.publicAvatar()) {
            downloadFilename = switch (contentType.getSubtype()) {
                case "jpeg" -> "avatar.jpg";
                case "png" -> "avatar.png";
                case "gif" -> "avatar.gif";
                default -> "avatar";
            };
        } else if (StringUtils.hasText(download.file().getOriginalFilename())) {
            downloadFilename = download.file().getOriginalFilename();
        }
        ContentDisposition.Builder disposition = ContentDisposition.inline();
        if (StandardCharsets.US_ASCII.newEncoder().canEncode(downloadFilename)) {
            disposition.filename(downloadFilename);
        } else {
            disposition.filename(downloadFilename, StandardCharsets.UTF_8);
        }

        return ResponseEntity.ok()
                .contentType(contentType)
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CACHE_CONTROL, download.publicAvatar() ? "no-store" : "private, no-store")
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.build().toString())
                .body(resource);
    }
}
