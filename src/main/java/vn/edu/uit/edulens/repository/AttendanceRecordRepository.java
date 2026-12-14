package vn.edu.uit.edulens.repository;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vn.edu.uit.edulens.entity.AttendanceRecord;
import vn.edu.uit.edulens.entity.enums.AttendanceStatus;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface AttendanceRecordRepository extends JpaRepository<AttendanceRecord, UUID> {
    List<AttendanceRecord> findBySessionId(UUID sessionId);

    @EntityGraph(attributePaths = "student")
    List<AttendanceRecord> findWithStudentBySessionId(UUID sessionId);
    List<AttendanceRecord> findByStudentId(UUID studentId);
    List<AttendanceRecord> findByStudentIdAndSessionIdIn(UUID studentId, Collection<UUID> sessionIds);
    Optional<AttendanceRecord> findBySessionIdAndStudentId(UUID sessionId, UUID studentId);
    Optional<AttendanceRecord> findBySessionIdAndDeviceId(UUID sessionId, String deviceId);
    boolean existsBySessionIdAndStudentId(UUID sessionId, UUID studentId);
    boolean existsBySessionIdAndDeviceId(UUID sessionId, String deviceId);

    @Query("SELECT COUNT(r) FROM AttendanceRecord r " +
           "WHERE r.session.courseClass.id = :classId " +
           "AND r.session.status = vn.edu.uit.edulens.entity.enums.SessionStatus.CLOSED " +
           "AND r.student.id = :studentId " +
           "AND r.status = vn.edu.uit.edulens.entity.enums.AttendanceStatus.PRESENT")
    long countPresentInClosedSessionsByStudent(
            @Param("classId") UUID classId,
            @Param("studentId") UUID studentId
    );

    @Query("SELECT COUNT(r) FROM AttendanceRecord r " +
           "WHERE r.session.courseClass.id = :classId " +
           "AND r.session.status = vn.edu.uit.edulens.entity.enums.SessionStatus.CLOSED " +
           "AND r.status = vn.edu.uit.edulens.entity.enums.AttendanceStatus.PRESENT")
    long countPresentInClosedSessions(@Param("classId") UUID classId);

    @Query("""
            select r.session.id as sessionId, r.student.id as studentId
            from AttendanceRecord r
            where r.session.courseClass.id = :classId
              and r.session.status = vn.edu.uit.edulens.entity.enums.SessionStatus.CLOSED
              and r.status = vn.edu.uit.edulens.entity.enums.AttendanceStatus.PRESENT
            """)
    List<PresentSessionStudent> findPresentSessionStudentsByClassId(@Param("classId") UUID classId);

    @Query("""
            select r.session.id as sessionId, r.student.id as studentId
            from AttendanceRecord r
            where r.session.courseClass.id = :classId
              and r.session.status = vn.edu.uit.edulens.entity.enums.SessionStatus.CLOSED
              and r.session.occurrenceKey is not null
            """)
    List<AttendanceSessionStudent> findSealedSessionStudentsByClassId(@Param("classId") UUID classId);

    @Query("""
            select count(r)
            from AttendanceRecord r
            join ClassMember m on m.courseClass.id = r.session.courseClass.id and m.student.id = r.student.id
            where r.session.id = :sessionId
              and r.status = vn.edu.uit.edulens.entity.enums.AttendanceStatus.PRESENT
            """)
    long countPresentMembersInSession(@Param("sessionId") UUID sessionId);

    @Query("""
            select r.session.id as sessionId, count(r.id) as presentCount
            from AttendanceRecord r
            join ClassMember m on m.courseClass.id = r.session.courseClass.id and m.student.id = r.student.id
            where r.session.id in :sessionIds
              and r.status = vn.edu.uit.edulens.entity.enums.AttendanceStatus.PRESENT
            group by r.session.id
            """)
    List<SessionPresentCount> countPresentMembersBySessionIds(@Param("sessionIds") Collection<UUID> sessionIds);

    interface AttendanceSessionStudent {
        UUID getSessionId();
        UUID getStudentId();
    }

    interface PresentSessionStudent {
        UUID getSessionId();
        UUID getStudentId();
    }

    interface SessionPresentCount {
        UUID getSessionId();
        long getPresentCount();
    }

    @Query("""
            select r.session.id as sessionId, r.student.id as studentId, r.status as status
            from AttendanceRecord r
            where r.session.courseClass.id in :classIds
              and r.session.status = vn.edu.uit.edulens.entity.enums.SessionStatus.CLOSED
            """)
    List<ClosedMark> findClosedMarksByClassIds(@Param("classIds") Collection<UUID> classIds);

    interface ClosedMark {
        UUID getSessionId();
        UUID getStudentId();
        AttendanceStatus getStatus();
    }
}
