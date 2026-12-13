package vn.edu.uit.edulens.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "stored_files")
@Getter
@NoArgsConstructor(access = lombok.AccessLevel.PROTECTED)
@AllArgsConstructor
public class StoredFile {

    @Id
    @Column(name = "storage_key", length = 140)
    private String storageKey;

    @Column(name = "uploaded_by", nullable = false, updatable = false)
    private UUID uploadedBy;

    @Column(name = "content_type", nullable = false, updatable = false, length = 120)
    private String contentType;

    @Column(name = "size_bytes", nullable = false, updatable = false)
    private long sizeBytes;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "first_attached_at")
    private Instant firstAttachedAt;

    @Column(name = "original_filename", columnDefinition = "text")
    private String originalFilename;

    public StoredFile(String storageKey, UUID uploadedBy, String contentType, long sizeBytes, Instant createdAt, Instant firstAttachedAt) {
        this(storageKey, uploadedBy, contentType, sizeBytes, createdAt, firstAttachedAt, null);
    }

    public void markAttached(Instant attachedAt) {
        if (firstAttachedAt == null) {
            firstAttachedAt = attachedAt;
        }
    }
}
