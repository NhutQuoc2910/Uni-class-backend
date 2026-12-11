package vn.edu.uit.edulens.repository;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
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
public interface AttendanceSessionRepository extends JpaRepository<AttendanceSession, UUID>, JpaSpecificationExecutor<AttendanceSession> {
    @Override
    @EntityGraph(attributePaths = {"courseClass", "courseClass.lecturer"})
    Page<AttendanceSession> findAll(Specification<AttendanceSession> specification, Pageable pageable);

    long countByCourseClassIdInAndStatusAndCreatedAtLessThanEqual(
            Collection<UUID> classIds,
            SessionStatus status,
            Instant cutoff
    );
    List<AttendanceSession> findByCourseClassIdOrderByCreatedAtDesc(UUID classId);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from AttendanceSession s where s.courseClass.id = :classId and s.occurrenceKey = :key")
    Optional<AttendanceSession> findForUpdateByOccurrence(@Param("classId") UUID classId, @Param("key") String key);
    List<AttendanceSession> findByCourseClassIdInAndOccurrenceKeyIn(Collection<UUID> classIds, Collection<String> occurrenceKeys);

    @Query("select s.id from AttendanceSession s where s.status = :status and s.scheduledEndAt <= :cutoff order by s.scheduledEndAt")
    List<UUID> findDueIds(@Param("status") SessionStatus status, @Param("cutoff") Instant cutoff, Pageable page);
    boolean existsByCourseClassIdAndStatus(UUID classId, SessionStatus status);
    boolean existsByIdAndCourseClassLecturerId(UUID id, UUID lecturerId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from AttendanceSession s where s.id = :id")
    Optional<AttendanceSession> findForUpdateById(@Param("id") UUID id);

    @EntityGraph(attributePaths = {"courseClass", "courseClass.lecturer"})
    Optional<AttendanceSession> findWithClassAndLecturerById(UUID id);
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
                   count(m.id) + count(case when s.occurrenceKey is not null then r.id else null end) as expectedCount,
                   count(case when r.status = vn.edu.uit.edulens.entity.enums.AttendanceStatus.PRESENT
                              then r.id else null end) as presentCount
            from AttendanceSession s
            left join ClassMember m on s.occurrenceKey is null and m.courseClass.id = s.courseClass.id
                    and m.joinedAt <= s.createdAt
            left join AttendanceRecord r on r.session.id = s.id
                    and (s.occurrenceKey is not null or r.student.id = m.student.id)
            where s.status = vn.edu.uit.edulens.entity.enums.SessionStatus.CLOSED
                    and s.courseClass.id in :classIds
            group by s.courseClass.id
            """)
    List<ClosedAttendanceTotals> summarizeClosedAttendance(@Param("classIds") Collection<UUID> classIds);

    @Query("""
            select s.id as sessionId, s.createdAt as createdAt,
                   count(m.id) + count(case when s.occurrenceKey is not null then r.id else null end) as expectedCount,
                   count(case when r.status = vn.edu.uit.edulens.entity.enums.AttendanceStatus.PRESENT
                              then r.id else null end) as presentCount
            from AttendanceSession s
            left join ClassMember m on s.occurrenceKey is null and m.courseClass.id = s.courseClass.id
                    and m.joinedAt <= s.createdAt
            left join AttendanceRecord r on r.session.id = s.id
                    and (s.occurrenceKey is not null or r.student.id = m.student.id)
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
                   count(m.id) + count(case when s.occurrenceKey is not null then r.id else null end) as expectedCount,
                   count(case when r.status = vn.edu.uit.edulens.entity.enums.AttendanceStatus.PRESENT
                              then r.id else null end) as presentCount
            from AttendanceSession s
            left join ClassMember m on s.occurrenceKey is null and m.courseClass.id = s.courseClass.id
                    and m.joinedAt <= s.createdAt
            left join AttendanceRecord r on r.session.id = s.id
                    and (s.occurrenceKey is not null or r.student.id = m.student.id)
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
