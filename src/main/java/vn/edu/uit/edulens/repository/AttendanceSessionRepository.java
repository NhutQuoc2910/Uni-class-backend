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
import org.springframework.transaction.annotation.Transactional;
import vn.edu.uit.edulens.entity.AttendanceSession;
import vn.edu.uit.edulens.entity.enums.SessionStatus;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface AttendanceSessionRepository extends JpaRepository<AttendanceSession, UUID>, JpaSpecificationExecutor<AttendanceSession> {
    @Query(value = """
            select id from attendance_sessions
            where class_id in (:classIds) and status = 'OPEN' order by id for update
            """, nativeQuery = true)
    List<UUID> lockOpenSessionIdsForAccountDeletion(List<UUID> classIds);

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

    @Transactional
    @Query(value = """
            select id from attendance_sessions where status = 'OPEN' and scheduled_end_at <= :cutoff
            order by scheduled_end_at, id limit 100 for update skip locked
            """, nativeQuery = true)
    List<UUID> findDueIds(@Param("cutoff") Instant cutoff);

    @Query(value = "select * from attendance_sessions where id = :id for update skip locked", nativeQuery = true)
    Optional<AttendanceSession> findForExpiryById(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from AttendanceSession s where s.courseClass.id = :classId and s.status = OPEN order by s.id")
    List<AttendanceSession> findOpenForRosterChange(@Param("classId") UUID classId);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select s from AttendanceSession s where s.courseClass.id in :classIds and s.status = OPEN
            order by s.courseClass.id, s.id
            """)
    List<AttendanceSession> findOpenForArchive(Collection<UUID> classIds);

    boolean existsByCourseClassId(UUID classId);

    boolean existsByCourseClassIdAndStatus(UUID classId, SessionStatus status);
    boolean existsByIdAndCourseClassLecturerId(UUID id, UUID lecturerId);

    @Query("""
            select count(s.id) > 0 from AttendanceSession s, User u
            where s.id = :sessionId and u.id = :userId and u.status = ACTIVE
              and (u.role = ROLE_ADMIN or (u.role = ROLE_LECTURER and s.courseClass.lecturer.id = u.id))
            """)
    boolean canReceiveLiveAttendance(UUID sessionId, UUID userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from AttendanceSession s where s.id = :id")
    Optional<AttendanceSession> findForUpdateById(@Param("id") UUID id);

    @Query("select s.courseClass.id from AttendanceSession s where s.id = :sessionId")
    Optional<UUID> findClassIdBySessionId(UUID sessionId);

    @EntityGraph(attributePaths = {"courseClass", "courseClass.lecturer"})
    Optional<AttendanceSession> findWithClassAndLecturerById(UUID id);
    @Query("""
            select count(s.id) from AttendanceSession s
            where s.courseClass.id = :classId and s.status = CLOSED
              and (s.occurrenceKey is null or exists (
                  select r.id from AttendanceRecord r where r.session = s and r.student.id = :studentId))
            """)
    long countEligibleClosedSessions(@Param("classId") UUID classId, @Param("studentId") UUID studentId);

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

        default int getRate() {
            return getExpectedCount() == 0 ? 0 : (int) Math.round(getPresentCount() * 100.0 / getExpectedCount());
        }
    }

    interface SessionAttendanceTotals {
        UUID getSessionId();
        Instant getCreatedAt();
        long getExpectedCount();
        long getPresentCount();
    }

    List<AttendanceSession> findByCourseClassIdInAndStatus(Collection<UUID> classIds, SessionStatus status);
}
