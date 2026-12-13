package vn.edu.uit.edulens.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.entity.Assignment;
import vn.edu.uit.edulens.entity.CourseClass;
import vn.edu.uit.edulens.entity.Material;
import vn.edu.uit.edulens.entity.StoredFile;
import vn.edu.uit.edulens.entity.Submission;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.repository.AssignmentRepository;
import vn.edu.uit.edulens.repository.MaterialRepository;
import vn.edu.uit.edulens.repository.StoredFileRepository;
import vn.edu.uit.edulens.repository.SubmissionRepository;
import vn.edu.uit.edulens.repository.UserRepository;
import vn.edu.uit.edulens.security.CustomUserDetails;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class FileAccessService {

    private final StoredFileRepository storedFiles;
    private final MaterialRepository materials;
    private final AssignmentRepository assignments;
    private final SubmissionRepository submissions;
    private final UserRepository users;
    private final ClassAccessService classAccess;
    private final AdminUrlValidator urlValidator;

    @Transactional
    public String attachManagedFile(String fileUrl, UUID actorId, Set<String> allowedFolders) {
        return attachManagedFile(fileUrl, actorId, allowedFolders, null);
    }

    @Transactional
    public String attachManagedFile(String fileUrl, UUID actorId, Set<String> allowedFolders, String previousUrl) {
        if (fileUrl == null || fileUrl.isBlank()) {
            return fileUrl;
        }
        AdminUrlValidator.UrlInspection inspected = urlValidator.inspect(fileUrl);
        if (inspected == null) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Đường dẫn tệp không hợp lệ");
        }
        if (inspected.externalLink()) {
            return inspected.safeUrl();
        }
        StoragePath path = StoragePath.parse(inspected.safeUrl());
        if (!allowedFolders.contains(path.folder())) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Tệp tải lên không phù hợp với mục đích sử dụng");
        }

        StoredFile stored = storedFiles.findForUpdate(path.key())
                .orElseThrow(() -> new AppException(ErrorCode.FILE_NOT_FOUND));
        if (!stored.getUploadedBy().equals(actorId)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        AdminUrlValidator.UrlInspection previous = urlValidator.inspect(previousUrl);
        boolean unchanged = inspected.equals(previous);
        if (!unchanged && (stored.getFirstAttachedAt() != null || references(path).hasAny())) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        stored.markAttached(Instant.now());
        return path.url();
    }

    // Only used by callers after they have authorized access to the linked assignment.
    @Transactional(readOnly = true)
    public String displayNameForLinkedFile(String url) {
        StoragePath path = StoragePath.parse(url);
        return path == null ? null : storedFiles.findById(path.key()).map(StoredFile::getOriginalFilename).orElse(null);
    }

    @Transactional(readOnly = true)
    public java.util.Map<String, String> displayNamesForLinkedFiles(java.util.Collection<String> urls) {
        java.util.Map<String, String> urlToKey = new java.util.HashMap<>();
        for (String url : urls) {
            StoragePath path = StoragePath.parse(url);
            if (path != null) urlToKey.put(url, path.key());
        }
        if (urlToKey.isEmpty()) return java.util.Map.of();
        java.util.Map<String, String> namesByKey = new java.util.HashMap<>();
        for (StoredFile file : storedFiles.findAllById(new java.util.HashSet<>(urlToKey.values()))) {
            if (file.getOriginalFilename() != null) namesByKey.put(file.getStorageKey(), file.getOriginalFilename());
        }
        java.util.Map<String, String> result = new java.util.HashMap<>();
        urlToKey.forEach((url, key) -> { if (namesByKey.containsKey(key)) result.put(url, namesByKey.get(key)); });
        return result;
    }

    @Transactional(readOnly = true)
    public Download requireDownload(String folder, String fileName, CustomUserDetails actor) {
        StoragePath path = new StoragePath(folder, fileName);
        StoredFile stored = storedFiles.findById(path.key())
                .orElseThrow(() -> new AppException(ErrorCode.FILE_NOT_FOUND));
        FileReferences refs = references(path);
        if (refs.publicAvatar()) {
            return new Download(stored, true);
        }
        if (actor == null) {
            throw new AppException(ErrorCode.UNAUTHORIZED);
        }
        if (refs.hasAny() ? canReadLinkedFile(refs, actor)
                : stored.getFirstAttachedAt() == null && stored.getUploadedBy().equals(actor.getId())) {
            return new Download(stored, false);
        }
        throw new AppException(ErrorCode.FORBIDDEN);
    }

    private boolean canReadLinkedFile(FileReferences refs, CustomUserDetails actor) {
        UUID actorId = actor.getId();
        Role role = actor.getUser().getRole();
        return switch (role) {
            case ROLE_ADMIN -> true;
            case ROLE_LECTURER -> refs.classes().stream().anyMatch(course -> classAccess.isLecturer(course, actorId))
                    || refs.submissions().stream().anyMatch(submission ->
                            classAccess.isLecturer(submission.getAssignment().getCourseClass(), actorId));
            case ROLE_STUDENT -> refs.classes().stream().anyMatch(course ->
                    classAccess.isCurrentStudent(course.getId(), actorId))
                    || refs.submissions().stream().anyMatch(submission -> submission.getStudent().getId().equals(actorId)
                            && classAccess.isCurrentStudent(submission.getAssignment().getCourseClass().getId(), actorId));
        };
    }

    private FileReferences references(StoragePath path) {
        String url = path.url();
        return switch (path.folder()) {
            case "materials" -> new FileReferences(materials.findManagedFilesByUrl(url).stream()
                    .map(Material::getCourseClass).toList(), List.of(), false);
            case "assignments" -> new FileReferences(assignments.findAllByAttachmentUrl(url).stream()
                    .map(Assignment::getCourseClass).toList(), submissions.findAllByFileUrl(url), false);
            case "submissions" -> new FileReferences(List.of(), submissions.findAllByFileUrl(url), false);
            case "avatars" -> new FileReferences(List.of(), List.of(), users.existsByAvatarUrl(url));
            default -> throw new IllegalStateException("Unknown storage folder");
        };
    }

    private record FileReferences(List<CourseClass> classes, List<Submission> submissions, boolean publicAvatar) {
        boolean hasAny() {
            return publicAvatar || !classes.isEmpty() || !submissions.isEmpty();
        }
    }

    public record Download(StoredFile file, boolean publicAvatar) {
    }
}
