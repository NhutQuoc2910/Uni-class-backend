package vn.edu.uit.edulens.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.Locale;
import java.util.regex.Pattern;

@Component
public class AdminUrlValidator {

    private static final String INTERNAL_PREFIX = "/api/v1/storage/files/";
    private static final Pattern FOLDER_PATTERN = Pattern.compile("^[A-Za-z0-9_-]+$");

    private final URI trustedSupabaseBase;
    private final String supabaseBucket;

    @Autowired
    public AdminUrlValidator(
            @Value("${storage.supabase.url:}") String supabaseUrl,
            @Value("${storage.supabase.bucket:uniclass-files}") String supabaseBucket
    ) {
        this.trustedSupabaseBase = parseSupabaseBase(supabaseUrl);
        this.supabaseBucket = supabaseBucket == null || supabaseBucket.isBlank()
                ? "uniclass-files"
                : supabaseBucket.trim();
    }

    public UrlInspection inspect(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return null;
        }
        String trimmed = rawUrl.trim();
        if (containsControlOrBackslash(trimmed)) {
            return null;
        }
        if (trimmed.startsWith("/")) {
            return inspectInternalStoragePath(trimmed);
        }
        return inspectHttpUrl(trimmed);
    }

    private UrlInspection inspectInternalStoragePath(String trimmed) {
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.contains("%2f") || lower.contains("%5c") || lower.contains("%2e") || lower.contains("%00")) {
            return null;
        }
        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException ex) {
            return null;
        }
        if (uri.getScheme() != null
                || uri.getRawAuthority() != null
                || uri.getHost() != null
                || uri.getRawUserInfo() != null
                || uri.getRawQuery() != null
                || uri.getRawFragment() != null) {
            return null;
        }
        String rawPath = uri.getRawPath();
        String decodedPath = uri.getPath();
        if (!hasValidInternalSegments(rawPath) || !hasValidInternalSegments(decodedPath)) {
            return null;
        }
        return new UrlInspection(trimmed, false);
    }

    private boolean hasValidInternalSegments(String path) {
        if (path == null || !path.startsWith(INTERNAL_PREFIX)) {
            return false;
        }
        String remainder = path.substring(INTERNAL_PREFIX.length());
        int slashIdx = remainder.indexOf('/');
        if (slashIdx <= 0 || slashIdx >= remainder.length() - 1) {
            return false;
        }
        String folder = remainder.substring(0, slashIdx);
        String fileName = remainder.substring(slashIdx + 1);
        if (fileName.contains("/") || fileName.contains("\\")) {
            return false;
        }
        if (!FOLDER_PATTERN.matcher(folder).matches()) {
            return false;
        }
        return !fileName.isBlank()
                && !".".equals(fileName)
                && !"..".equals(fileName)
                && !fileName.contains("..");
    }

    private UrlInspection inspectHttpUrl(String trimmed) {
        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException ex) {
            return null;
        }
        String scheme = uri.getScheme();
        if (scheme == null || (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))) {
            return null;
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            return null;
        }
        if (uri.getRawUserInfo() != null || uri.getUserInfo() != null) {
            return null;
        }
        boolean trustedSupabase = isTrustedSupabaseUrl(uri, scheme, host);
        return new UrlInspection(trimmed, !trustedSupabase);
    }

    private boolean isTrustedSupabaseUrl(URI uri, String scheme, String host) {
        if (trustedSupabaseBase == null) {
            return false;
        }
        String expectedScheme = trustedSupabaseBase.getScheme();
        String expectedHost = trustedSupabaseBase.getHost();
        if (expectedScheme == null || expectedHost == null) {
            return false;
        }
        if (!expectedScheme.equalsIgnoreCase(scheme)
                || !expectedHost.equalsIgnoreCase(host)
                || uri.getPort() != trustedSupabaseBase.getPort()) {
            return false;
        }
        String basePath = trustedSupabaseBase.getPath() == null ? "" : trustedSupabaseBase.getPath();
        while (basePath.endsWith("/")) {
            basePath = basePath.substring(0, basePath.length() - 1);
        }
        String expectedPrefix = basePath + "/storage/v1/object/public/" + supabaseBucket + "/";
        String path = uri.getPath();
        return path != null && path.startsWith(expectedPrefix) && !path.contains("..");
    }

    private static URI parseSupabaseBase(String supabaseUrl) {
        if (supabaseUrl == null || supabaseUrl.isBlank()) {
            return null;
        }
        try {
            URI parsed = URI.create(supabaseUrl.trim());
            if (parsed.getScheme() == null || parsed.getHost() == null) {
                return null;
            }
            return parsed;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static boolean containsControlOrBackslash(String value) {
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (ch < 0x20 || ch == 0x7F || ch == '\\') {
                return true;
            }
        }
        return false;
    }

    public record UrlInspection(String safeUrl, boolean externalLink) {
    }
}
