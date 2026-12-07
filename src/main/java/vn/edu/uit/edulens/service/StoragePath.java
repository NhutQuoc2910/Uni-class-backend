package vn.edu.uit.edulens.service;

import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

record StoragePath(String folder, String fileName) {

    static final String URL_PREFIX = "/api/v1/storage/files/";
    private static final Set<String> FOLDERS = Set.of("materials", "assignments", "submissions", "avatars");
    private static final Pattern FILE_NAME = Pattern.compile("[A-Za-z0-9_-][A-Za-z0-9._-]{0,127}");

    StoragePath {
        if (!isValid(folder, fileName)) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Đường dẫn tệp không hợp lệ");
        }
    }

    static StoragePath parse(String path) {
        if (path == null || !path.startsWith(URL_PREFIX)) {
            return null;
        }
        String[] segments = path.substring(URL_PREFIX.length()).split("/", -1);
        return segments.length == 2 && isValid(segments[0], segments[1])
                ? new StoragePath(segments[0], segments[1])
                : null;
    }

    static String uploadFolder(String folder) {
        if (folder == null || folder.isBlank()) {
            return "materials";
        }
        String normalized = folder.trim().toLowerCase(Locale.ROOT);
        if (!FOLDERS.contains(normalized)) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Thư mục tải lên không hợp lệ");
        }
        return normalized;
    }

    private static boolean isValid(String folder, String fileName) {
        return folder != null && FOLDERS.contains(folder) && fileName != null
                && FILE_NAME.matcher(fileName).matches() && !fileName.contains("..");
    }

    String key() {
        return folder + "/" + fileName;
    }

    String url() {
        return URL_PREFIX + key();
    }
}
