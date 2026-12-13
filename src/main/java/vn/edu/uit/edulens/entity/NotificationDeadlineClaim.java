package vn.edu.uit.edulens.entity;
import jakarta.persistence.*;
import java.io.Serializable;
import java.util.UUID;
@Entity @Table(name="notification_deadline_claims") @IdClass(NotificationDeadlineClaim.Key.class)
public class NotificationDeadlineClaim {
 @Id @Column(name="assignment_id") private UUID assignmentId;
 @Id @Column(name="student_id") private UUID studentId;
 public static class Key implements Serializable {
  public UUID assignmentId; public UUID studentId;
  public Key() {}
  @Override public boolean equals(Object o) { return o instanceof Key k && java.util.Objects.equals(assignmentId,k.assignmentId) && java.util.Objects.equals(studentId,k.studentId); }
  @Override public int hashCode() { return java.util.Objects.hash(assignmentId,studentId); }
 }
}
