package vn.edu.uit.edulens.repository;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.Instant;
import java.util.Collection;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import vn.edu.uit.edulens.entity.AttendanceSession;
import vn.edu.uit.edulens.entity.enums.SessionStatus;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface AttendanceSessionRepository extends JpaRepository<AttendanceSession, UUID> {
    List<AttendanceSession> findByCourseClassIdOrderByCreatedAtDesc(UUID classId);
    Optional<AttendanceSession> findFirstByCourseClassIdAndStatus(UUID classId, SessionStatus status);
    Optional<AttendanceSession> findFirstByStatusOrderByCreatedAtDesc(SessionStatus status);
    boolean existsByCourseClassIdAndStatus(UUID classId, SessionStatus status);
    long countByCourseClassIdAndStatus(UUID classId, SessionStatus status);
    long countByCourseClassIdInAndStatus(Collection<UUID> classIds, SessionStatus status);

    @EntityGraph(attributePaths = {"courseClass", "courseClass.lecturer"})
    List<AttendanceSession> findByCourseClassIdInOrderByCreatedAtDesc(Collection<UUID> classIds, Pageable pageable);

    @Query("select s.createdAt from AttendanceSession s where s.courseClass.id in :classIds and s.createdAt >= :since")
    List<Instant> findCreatedAtByCourseClassIdInAndCreatedAtGreaterThanEqual(
            @Param("classIds") Collection<UUID> classIds,
            @Param("since") Instant since
    );

    @Query("""
            select s.courseClass.id as classId, count(distinct s.id) as closedSessionCount,
                   count(m.id) as expectedCount, count(r.id) as presentCount
            from AttendanceSession s
            left join ClassMember m on m.courseClass.id = s.courseClass.id and m.joinedAt <= s.createdAt
            left join AttendanceRecord r on r.session.id = s.id and r.student.id = m.student.id
                    and r.status = vn.edu.uit.edulens.entity.enums.AttendanceStatus.PRESENT
            where s.status = vn.edu.uit.edulens.entity.enums.SessionStatus.CLOSED
                    and s.courseClass.id in :classIds
            group by s.courseClass.id
            """)
    List<ClosedAttendanceTotals> summarizeClosedAttendance(@Param("classIds") Collection<UUID> classIds);

    @Query("""
            select s.id as sessionId, s.createdAt as createdAt,
                   count(m.id) as expectedCount, count(r.id) as presentCount
            from AttendanceSession s
            left join ClassMember m on m.courseClass.id = s.courseClass.id and m.joinedAt <= s.createdAt
            left join AttendanceRecord r on r.session.id = s.id and r.student.id = m.student.id
                    and r.status = vn.edu.uit.edulens.entity.enums.AttendanceStatus.PRESENT
            where s.status = vn.edu.uit.edulens.entity.enums.SessionStatus.CLOSED
              and s.courseClass.id in :classIds
              and s.createdAt >= :since
            group by s.id, s.createdAt
            """)
    List<SessionAttendanceTotals> summarizeClosedAttendanceBySession(
            @Param("classIds") Collection<UUID> classIds,
            @Param("since") Instant since
    );

    @Query("""
            select s.id as sessionId, s.createdAt as createdAt,
                   count(m.id) as expectedCount, count(r.id) as presentCount
            from AttendanceSession s
            left join ClassMember m on m.courseClass.id = s.courseClass.id and m.joinedAt <= s.createdAt
            left join AttendanceRecord r on r.session.id = s.id and r.student.id = m.student.id
                    and r.status = vn.edu.uit.edulens.entity.enums.AttendanceStatus.PRESENT
            where s.status = vn.edu.uit.edulens.entity.enums.SessionStatus.CLOSED
              and s.id in :sessionIds
            group by s.id, s.createdAt
            """)
    List<SessionAttendanceTotals> summarizeClosedAttendanceBySessionIds(@Param("sessionIds") Collection<UUID> sessionIds);

    interface ClosedAttendanceTotals {
        UUID getClassId();
        long getClosedSessionCount();
        long getExpectedCount();
        long getPresentCount();
    }

    interface SessionAttendanceTotals {
        UUID getSessionId();
        Instant getCreatedAt();
        long getExpectedCount();
        long getPresentCount();
    }
}
