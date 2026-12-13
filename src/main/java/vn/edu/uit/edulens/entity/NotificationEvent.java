package vn.edu.uit.edulens.entity;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
@Entity @Table(name="notification_event")
public class NotificationEvent {
 @Id private UUID id;
 @Column(nullable=false,length=320) private String recipient;
 @Column(nullable=false) private UUID classId;
 @Column(nullable=false,columnDefinition="text") private String title;
 @Column(nullable=false,columnDefinition="text") private String body;
 @Column(nullable=false,length=40) private String category;
 @Column(length=100) private String legacyId;
 @Column(nullable=false) private Instant createdAt;
 @Column(nullable=false) private boolean unread;
 @Column(nullable=false,length=20) private String emailStatus;
 @Column(nullable=false) private int attempts;
 @Column(nullable=false) private Instant nextAttempt;
}
