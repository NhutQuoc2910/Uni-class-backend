package vn.edu.uit.edulens.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

@Component
public class AdminUrlValidator {

    private final Set<Origin> trustedOrigins;

    public AdminUrlValidator(@Value("${storage.trusted-origins:}") String configuredOrigins) {
        trustedOrigins = Arrays.stream(configuredOrigins.split(","))
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .map(AdminUrlValidator::parseOrigin)
                .collect(Collectors.toUnmodifiableSet());
    }

    public UrlInspection inspect(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank() || containsControlOrBackslash(rawUrl)) {
            return null;
        }
        String trimmed = rawUrl.trim();
        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException e) {
            return null;
        }

        if (trimmed.startsWith("/") && uri.getRawAuthority() == null) {
            return inspectStoragePath(uri);
        }

        Origin origin = Origin.from(uri);
        if (origin == null) {
            return null;
        }
        if (trustedOrigins.contains(origin) && isStorageRoute(uri)) {
            return inspectStoragePath(uri);
        }
        return new UrlInspection(trimmed, true);
    }

    private UrlInspection inspectStoragePath(URI uri) {
        if (uri.getRawQuery() != null || uri.getRawFragment() != null) {
            return null;
        }
        StoragePath path = StoragePath.parse(uri.getRawPath());
        return path == null ? null : new UrlInspection(path.url(), false);
    }

    private static boolean isStorageRoute(URI uri) {
        return uri.getRawPath().startsWith(StoragePath.URL_PREFIX)
                || uri.normalize().getPath().startsWith(StoragePath.URL_PREFIX);
    }

    private static Origin parseOrigin(String value) {
        URI uri = URI.create(value);
        Origin origin = Origin.from(uri);
        if (origin == null || uri.getRawQuery() != null || uri.getRawFragment() != null
                || (!uri.getRawPath().isEmpty() && !uri.getRawPath().equals("/"))) {
            throw new IllegalArgumentException("storage.trusted-origins requires HTTP(S) origins");
        }
        return origin;
    }

    private static boolean containsControlOrBackslash(String value) {
        return value.chars().anyMatch(ch -> ch < 0x20 || ch == 0x7f || ch == '\\');
    }

    private record Origin(String scheme, String host, int port) {
        static Origin from(URI uri) {
            String scheme = uri.getScheme();
            if (scheme == null || uri.getHost() == null || uri.getRawUserInfo() != null || uri.getPort() > 65535) {
                return null;
            }
            scheme = scheme.toLowerCase(Locale.ROOT);
            if (!scheme.equals("http") && !scheme.equals("https")) {
                return null;
            }
            int port = uri.getPort() == -1 ? (scheme.equals("https") ? 443 : 80) : uri.getPort();
            return new Origin(scheme, uri.getHost().toLowerCase(Locale.ROOT), port);
        }
    }

    public record UrlInspection(String safeUrl, boolean externalLink) {
    }
}
