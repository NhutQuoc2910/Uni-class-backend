package vn.edu.uit.edulens.entity;

import jakarta.persistence.*;
import lombok.*;
import vn.edu.uit.edulens.entity.enums.AttendanceStatus;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
    name = "attendance_records",
    uniqueConstraints = {
        @UniqueConstraint(columnNames = {"session_id", "student_id"}),
        @UniqueConstraint(columnNames = {"session_id", "device_id"})
    }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AttendanceRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "session_id", nullable = false)
    private AttendanceSession session;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "student_id", nullable = false)
    private User student;

    @Column(name = "device_id")
    private String deviceId;

    @Column(name = "verified_bssid", length = 100)
    private String verifiedBssid;

    private Double latitude;

    private Double longitude;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    @Builder.Default
    private AttendanceStatus status = AttendanceStatus.PRESENT;

    @Column(name = "manually_updated_by")
    private UUID manuallyUpdatedBy;

    @Column(name = "manually_updated_at")
    private Instant manuallyUpdatedAt;

    @Column(name = "scanned_at", nullable = false)
    @Builder.Default
    private Instant scannedAt = Instant.now();

    public enum Source { DEVICE_REPORTED_GPS, LECTURER }

    /** Provenance of the current mark, derived from its persisted GPS and lecturer audit fields. */
    public Source getSource() {
        boolean hasGpsCheckIn = session != null && session.getOccurrenceKey() != null
                && deviceId != null && latitude != null && longitude != null;
        if (manuallyUpdatedBy != null && (!hasGpsCheckIn || status == AttendanceStatus.ABSENT
                || manuallyUpdatedAt == null || !scannedAt.isAfter(manuallyUpdatedAt))) {
            return Source.LECTURER;
        }
        return hasGpsCheckIn ? Source.DEVICE_REPORTED_GPS : null;
    }
}
