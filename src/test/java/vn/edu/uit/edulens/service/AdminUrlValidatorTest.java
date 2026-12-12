package vn.edu.uit.edulens.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AdminUrlValidatorTest {

    private final AdminUrlValidator validator = new AdminUrlValidator("https://api.uniclass.example");

    @Test
    void canonicalizesStorageUrlOnlyForTrustedOrigin() {
        String path = "/api/v1/storage/files/materials/slide-01.pdf";
        assertThat(validator.inspect("https://api.uniclass.example" + path))
                .isEqualTo(new AdminUrlValidator.UrlInspection(path, false));
        String untrusted = "https://api.uniclass.example:8443" + path;
        assertThat(validator.inspect(untrusted))
                .isEqualTo(new AdminUrlValidator.UrlInspection(untrusted, true));
    }

    @Test
    void acceptsValidInternalStorageFileAsTrusted() {
        AdminUrlValidator.UrlInspection result = validator.inspect("/api/v1/storage/files/materials/slide-01.pdf");

        assertThat(result).isNotNull();
        assertThat(result.safeUrl()).isEqualTo("/api/v1/storage/files/materials/slide-01.pdf");
        assertThat(result.externalLink()).isFalse();
    }

    @Test
    void preservesExternalStorageLinks() {
        String externalStorageUrl = "https://files.example.test/storage/v1/object/public/uniclass-files/assignments/de-thi.pdf";

        AdminUrlValidator.UrlInspection result = validator.inspect(externalStorageUrl);

        assertThat(result).isNotNull();
        assertThat(result.safeUrl()).isEqualTo(externalStorageUrl);
        assertThat(result.externalLink()).isTrue();
    }

    @Test
    void classifiesThirdPartyHttpsUrlAsExternalLink() {
        String external = "https://drive.google.com/file/d/abc123/view";

        AdminUrlValidator.UrlInspection result = validator.inspect(external);

        assertThat(result).isNotNull();
        assertThat(result.safeUrl()).isEqualTo(external);
        assertThat(result.externalLink()).isTrue();
    }

    @Test
    void rejectsEncodedSeparatorsTraversalAndUnexpectedSegmentsOnInternalPaths() {
        assertThat(validator.inspect("/api/v1/storage/files/materials/%2e%2e/secret.txt")).isNull();
        assertThat(validator.inspect("/api/v1/storage/files/materials/sub%2ffile.pdf")).isNull();
        assertThat(validator.inspect("/api/v1/storage/files/materials/sub%5cfile.pdf")).isNull();
        assertThat(validator.inspect("/api/v1/storage/files/materials/file%00.pdf")).isNull();
        assertThat(validator.inspect("/api/v1/storage/files/materials/../secret.txt")).isNull();
        assertThat(validator.inspect("/api/v1/storage/files/materials/a/b.pdf")).isNull();
        assertThat(validator.inspect("/api/v1/storage/files/materials/")).isNull();
        assertThat(validator.inspect("/api/v1/storage/files/bad$dir/file.pdf")).isNull();
        assertThat(validator.inspect("/api/v1/storage/files/materials/file.pdf?download=1")).isNull();
        assertThat(validator.inspect("/api/v1/storage/files/materials/file.pdf#top")).isNull();
        assertThat(validator.inspect("/api/v1/storage/files/materials/..")).isNull();
    }

    @Test
    void rejectsUnsafeSchemesUserInfoAndControlCharacters() {
        assertThat(validator.inspect(null)).isNull();
        assertThat(validator.inspect("   ")).isNull();
        assertThat(validator.inspect("javascript:alert(1)")).isNull();
        assertThat(validator.inspect("data:text/html,<script>alert(1)</script>")).isNull();
        assertThat(validator.inspect("vbscript:msgbox(1)")).isNull();
        assertThat(validator.inspect("file:///etc/passwd")).isNull();
        assertThat(validator.inspect("https://files.example.test@evil.com/file.pdf")).isNull();
        assertThat(validator.inspect("https://drive.google.com/a\nb")).isNull();
        assertThat(validator.inspect("/api/v1/storage/files\\materials\\a.pdf")).isNull();
        assertThat(validator.inspect("materials/slide.pdf")).isNull();
    }
}
