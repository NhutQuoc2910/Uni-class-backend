package vn.edu.uit.edulens.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.PathResource;
import org.springframework.core.io.Resource;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;
import vn.edu.uit.edulens.dto.response.FileUploadResponse;
import vn.edu.uit.edulens.entity.StoredFile;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.StoredFileRepository;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.FileImageInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;

@Slf4j
@Service
public class StorageService {

    private static final long MAX_FILE_SIZE = 25L * 1024 * 1024;
    private static final long MAX_AVATAR_PIXELS = 24_000_000;
    private static final Map<String, String> CONTENT_TYPES = Map.ofEntries(
            Map.entry("pdf", "application/pdf"),
            Map.entry("doc", "application/msword"),
            Map.entry("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
            Map.entry("xls", "application/vnd.ms-excel"),
            Map.entry("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
            Map.entry("ppt", "application/vnd.ms-powerpoint"),
            Map.entry("pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation"),
            Map.entry("zip", "application/zip"),
            Map.entry("rar", "application/vnd.rar"),
            Map.entry("7z", "application/x-7z-compressed"),
            Map.entry("txt", "text/plain"),
            Map.entry("jpg", "image/jpeg"),
            Map.entry("jpeg", "image/jpeg"),
            Map.entry("png", "image/png"),
            Map.entry("gif", "image/gif"),
            Map.entry("webp", "image/webp"),
            Map.entry("heic", "image/heic"),
            Map.entry("heif", "image/heif")
    );

    private final StoredFileRepository storedFiles;
    private final Path root;

    public StorageService(StoredFileRepository storedFiles, @Value("${storage.local-dir:uploads}") String localDir) {
        this.storedFiles = storedFiles;
        this.root = Path.of(localDir).toAbsolutePath().normalize();
    }

    @Transactional
    public FileUploadResponse uploadFile(MultipartFile file, String folder, UUID uploaderId) {
        if (uploaderId == null) {
            throw new AppException(ErrorCode.UNAUTHORIZED);
        }
        if (file == null || file.isEmpty()) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Tệp tải lên không được để trống");
        }
        if (file.getSize() > MAX_FILE_SIZE) {
            throw new AppException(ErrorCode.FILE_TOO_LARGE);
        }

        String cleanFolder = StoragePath.uploadFolder(folder);
        boolean avatar = "avatars".equals(cleanFolder);
        String originalName = file.getOriginalFilename() == null ? "" : file.getOriginalFilename();
        originalName = originalName.replace('\\', '/');
        originalName = originalName.substring(originalName.lastIndexOf('/') + 1).replaceAll("[\\p{Cntrl}]", "");
        int lastDot = originalName.lastIndexOf('.');
        String baseName = lastDot < 0 ? originalName : originalName.substring(0, lastDot);
        String extension = lastDot < 0 ? "" : originalName.substring(lastDot + 1).toLowerCase(Locale.ROOT);
        boolean inferExtension = extension.isEmpty() || extension.equals("bin");
        if (!inferExtension && !CONTENT_TYPES.containsKey(extension)) {
            throw new AppException(ErrorCode.INVALID_FILE_TYPE);
        }
        if (inferExtension && !avatar) {
            extension = extensionFromContentType(file.getContentType());
        }

        Path folderPath = root.resolve(cleanFolder);
        Path temp = null;
        Path written = null;
        boolean saved = false;
        try {
            Files.createDirectories(folderPath);
            if (!Files.isDirectory(folderPath, NOFOLLOW_LINKS)) {
                throw new IOException("Upload folder is not a directory");
            }
            temp = Files.createTempFile(folderPath, ".upload-", ".tmp");
            try (InputStream input = file.getInputStream(); OutputStream output = Files.newOutputStream(temp)) {
                input.transferTo(output);
            }
            long size = Files.size(temp);
            if (size == 0) {
                throw new AppException(ErrorCode.INVALID_INPUT, "Tệp tải lên không được để trống");
            }
            if (size > MAX_FILE_SIZE) {
                throw new AppException(ErrorCode.FILE_TOO_LARGE);
            }
            if (avatar) {
                extension = detectAvatarExtension(temp);
            }
            String contentType = CONTENT_TYPES.get(extension);
            String storageName = UUID.randomUUID().toString();
            if (!avatar) {
                String sanitized = baseName.replaceAll("[^A-Za-z0-9_-]", "_");
                storageName += "-" + sanitized.substring(0, Math.min(sanitized.length(), 50));
            }
            StoragePath path = new StoragePath(cleanFolder, storageName + "." + extension);
            Path target = folderPath.resolve(path.fileName());
            Files.move(temp, target, ATOMIC_MOVE);
            written = target;

            storedFiles.saveAndFlush(new StoredFile(path.key(), uploaderId, contentType, size, Instant.now(), null, originalName));
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCompletion(int status) {
                        if (status == STATUS_ROLLED_BACK) {
                            deleteIfPresent(target);
                        }
                    }
                });
            }
            saved = true;
            return FileUploadResponse.builder()
                    .fileName(originalName)
                    .fileUrl(path.url())
                    .fileType(contentType)
                    .fileSize(size)
                    .build();
        } catch (IOException | DataAccessException e) {
            log.warn("Could not store uploaded file in {}", cleanFolder, e);
            throw new AppException(ErrorCode.FILE_UPLOAD_FAILED);
        } finally {
            deleteIfPresent(temp);
            if (!saved) {
                deleteIfPresent(written);
            }
        }
    }

    public Resource loadFileAsResource(String folder, String fileName) {
        StoragePath path = new StoragePath(folder, fileName);
        Path directory = root.resolve(path.folder());
        Path file = directory.resolve(path.fileName());
        if (!Files.isDirectory(directory, NOFOLLOW_LINKS)
                || !Files.isRegularFile(file, NOFOLLOW_LINKS) || !Files.isReadable(file)) {
            throw new AppException(ErrorCode.FILE_NOT_FOUND);
        }
        return new PathResource(file);
    }

    private static String extensionFromContentType(String rawType) {
        String type = rawType == null ? "" : rawType.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        return switch (type) {
            case "image/jpeg", "image/jpg" -> "jpg";
            case "application/x-zip-compressed", "application/x-zip" -> "zip";
            case "application/x-rar-compressed", "application/x-rar" -> "rar";
            default -> CONTENT_TYPES.entrySet().stream()
                    .filter(entry -> entry.getValue().equals(type))
                    .map(Map.Entry::getKey)
                    .findFirst().orElseThrow(() -> new AppException(ErrorCode.INVALID_FILE_TYPE));
        };
    }

    private static String detectAvatarExtension(Path path) {
        try (FileImageInputStream image = new FileImageInputStream(path.toFile())) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(image);
            if (!readers.hasNext()) {
                throw new AppException(ErrorCode.INVALID_FILE_TYPE);
            }
            ImageReader reader = readers.next();
            try {
                String extension = switch (reader.getFormatName().toLowerCase(Locale.ROOT)) {
                    case "jpeg" -> "jpg";
                    case "png" -> "png";
                    case "gif" -> "gif";
                    default -> throw new AppException(ErrorCode.INVALID_FILE_TYPE);
                };
                reader.setInput(image, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width <= 0 || height <= 0 || (long) width * height > MAX_AVATAR_PIXELS) {
                    throw new AppException(ErrorCode.INVALID_FILE_TYPE);
                }
                ImageReadParam sample = reader.getDefaultReadParam();
                int step = Math.max(1, (Math.max(width, height) + 1023) / 1024);
                sample.setSourceSubsampling(step, step, 0, 0);
                reader.read(0, sample);
                return extension;
            } finally {
                reader.dispose();
            }
        } catch (IOException e) {
            throw new AppException(ErrorCode.INVALID_FILE_TYPE);
        }
    }

    private static void deleteIfPresent(Path path) {
        if (path != null) {
            try {
                Files.deleteIfExists(path);
            } catch (IOException e) {
                log.warn("Could not remove incomplete storage entry {}", path.getFileName(), e);
            }
        }
    }
}
