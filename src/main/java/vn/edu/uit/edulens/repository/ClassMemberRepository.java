package vn.edu.uit.edulens.repository;

import java.util.Collection;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vn.edu.uit.edulens.entity.ClassMember;
import vn.edu.uit.edulens.entity.enums.ClassStatus;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface ClassMemberRepository extends JpaRepository<ClassMember, UUID> {
    List<ClassMember> findByCourseClassId(UUID classId);

    @EntityGraph(attributePaths = "student")
    List<ClassMember> findWithStudentByCourseClassId(UUID classId);
    List<ClassMember> findByStudentId(UUID studentId);

    @EntityGraph(attributePaths = "courseClass")
    List<ClassMember> findByStudentIdAndCourseClassStatus(UUID studentId, ClassStatus status);

    @Query("""
            select m.courseClass.id from ClassMember m
            where m.student.id = :studentId and m.courseClass.id in :classIds
            """)
    List<UUID> findEnrolledClassIds(UUID studentId, Collection<UUID> classIds);

    Optional<ClassMember> findByCourseClassIdAndStudentId(UUID classId, UUID studentId);
    boolean existsByCourseClassIdAndStudentId(UUID classId, UUID studentId);
    long countByCourseClassId(UUID classId);
    long countByStudentId(UUID studentId);


    /** Principal name used by Spring WebSocket user destinations is the account email. */
   @Query("""
            SELECT DISTINCT cm.student.email
            FROM ClassMember cm
            WHERE cm.courseClass.id = :classId
              AND cm.courseClass.status = vn.edu.uit.edulens.entity.enums.ClassStatus.ACTIVE
              AND cm.student.role = vn.edu.uit.edulens.entity.enums.Role.ROLE_STUDENT
              AND cm.student.status = vn.edu.uit.edulens.entity.enums.UserStatus.ACTIVE
            """)
    List<String> findStudentEmailsByCourseClassId(@Param("classId") UUID classId);
    @Query("""
            select m.courseClass.id as classId, count(m.id) as memberCount
            from ClassMember m
            where m.courseClass.id in :classIds
            group by m.courseClass.id
            """)
    List<ClassMemberCount> countByClassIds(@Param("classIds") Collection<UUID> classIds);

    interface ClassMemberCount {
        UUID getClassId();
        long getMemberCount();
    }

    @Query("""
            select count(m.id)
            from ClassMember m
            where m.courseClass.id in :activeClassIds
              and (
                  select count(s1.id) from AttendanceSession s1
                  where s1.courseClass.id = m.courseClass.id
                    and s1.status = vn.edu.uit.edulens.entity.enums.SessionStatus.CLOSED
                    and ((s1.occurrenceKey is null and m.joinedAt <= s1.createdAt)
                         or (s1.occurrenceKey is not null and exists (select 1 from AttendanceRecord eligible
                             where eligible.session.id = s1.id and eligible.student.id = m.student.id)))
              ) > 0
              and 5L * (
                  (select count(s2.id) from AttendanceSession s2
                   where s2.courseClass.id = m.courseClass.id
                     and s2.status = vn.edu.uit.edulens.entity.enums.SessionStatus.CLOSED
                     and ((s2.occurrenceKey is null and m.joinedAt <= s2.createdAt)
                          or (s2.occurrenceKey is not null and exists (select 1 from AttendanceRecord eligible
                              where eligible.session.id = s2.id and eligible.student.id = m.student.id))))
                  -
                  (select count(r2.id) from AttendanceRecord r2
                   where r2.session.courseClass.id = m.courseClass.id
                     and r2.session.status = vn.edu.uit.edulens.entity.enums.SessionStatus.CLOSED
                     and (r2.session.occurrenceKey is not null or m.joinedAt <= r2.session.createdAt)
                     and r2.student.id = m.student.id
                     and r2.status = vn.edu.uit.edulens.entity.enums.AttendanceStatus.PRESENT)
              ) > (
                  select count(s3.id) from AttendanceSession s3
                  where s3.courseClass.id = m.courseClass.id
                    and s3.status = vn.edu.uit.edulens.entity.enums.SessionStatus.CLOSED
                    and ((s3.occurrenceKey is null and m.joinedAt <= s3.createdAt)
                         or (s3.occurrenceKey is not null and exists (select 1 from AttendanceRecord eligible
                             where eligible.session.id = s3.id and eligible.student.id = m.student.id)))
              )
            """)
    long countHighAbsenceStudentsByActiveClassIds(@Param("activeClassIds") Collection<UUID> activeClassIds);

    @Query(
            value = """
                    select st.id as studentId,
                           st.fullName as fullName,
                           st.email as email,
                           st.studentId as studentCode,
                           c.id as classId,
                           c.code as classCode,
                           c.name as className,
                           c.semester as semester,
                           count(rec.id) as presentCount,
                           count(sess.id) as eligibleSessionCount
                    from ClassMember m
                    join m.student st
                    join m.courseClass c
                    join AttendanceSession sess on sess.courseClass.id = c.id
                         and sess.status = vn.edu.uit.edulens.entity.enums.SessionStatus.CLOSED
                         and ((sess.occurrenceKey is null and m.joinedAt <= sess.createdAt)
                              or (sess.occurrenceKey is not null and exists (select 1 from AttendanceRecord eligible
                                  where eligible.session.id = sess.id and eligible.student.id = m.student.id)))
                    left join AttendanceRecord rec on rec.session.id = sess.id
                         and rec.student.id = st.id
                         and rec.status = vn.edu.uit.edulens.entity.enums.AttendanceStatus.PRESENT
                    where c.id in :activeClassIds
                      and (
                           :pattern = ''
                           or lower(st.fullName) like :pattern escape '!'
                           or lower(st.email) like :pattern escape '!'
                           or lower(coalesce(st.studentId, '')) like :pattern escape '!'
                           or lower(c.code) like :pattern escape '!'
                           or lower(c.name) like :pattern escape '!'
                      )
                    group by m.id, st.id, st.fullName, st.email, st.studentId, c.id, c.code, c.name, c.semester
                    having 5L * (count(sess.id) - count(rec.id)) > count(sess.id)
                    order by (1.0 * (count(sess.id) - count(rec.id))) / count(sess.id) desc,
                             (count(sess.id) - count(rec.id)) desc,
                             lower(st.fullName) asc,
                             lower(c.code) asc,
                             st.id asc,
                             c.id asc
                    """,
            countQuery = """
                    select count(m.id)
                    from ClassMember m
                    join m.student st
                    join m.courseClass c
                    where c.id in :activeClassIds
                      and (
                           :pattern = ''
                           or lower(st.fullName) like :pattern escape '!'
                           or lower(st.email) like :pattern escape '!'
                           or lower(coalesce(st.studentId, '')) like :pattern escape '!'
                           or lower(c.code) like :pattern escape '!'
                           or lower(c.name) like :pattern escape '!'
                      )
                      and (
                          select count(s1.id) from AttendanceSession s1
                          where s1.courseClass.id = c.id
                            and s1.status = vn.edu.uit.edulens.entity.enums.SessionStatus.CLOSED
                            and ((s1.occurrenceKey is null and m.joinedAt <= s1.createdAt)
                                 or (s1.occurrenceKey is not null and exists (select 1 from AttendanceRecord eligible
                                     where eligible.session.id = s1.id and eligible.student.id = m.student.id)))
                      ) > 0
                      and 5L * (
                          (select count(s2.id) from AttendanceSession s2
                           where s2.courseClass.id = c.id
                             and s2.status = vn.edu.uit.edulens.entity.enums.SessionStatus.CLOSED
                             and ((s2.occurrenceKey is null and m.joinedAt <= s2.createdAt)
                                  or (s2.occurrenceKey is not null and exists (select 1 from AttendanceRecord eligible
                                      where eligible.session.id = s2.id and eligible.student.id = m.student.id))))
                          -
                          (select count(r2.id) from AttendanceRecord r2
                           where r2.session.courseClass.id = c.id
                             and r2.session.status = vn.edu.uit.edulens.entity.enums.SessionStatus.CLOSED
                             and (r2.session.occurrenceKey is not null or m.joinedAt <= r2.session.createdAt)
                             and r2.student.id = st.id
                             and r2.status = vn.edu.uit.edulens.entity.enums.AttendanceStatus.PRESENT)
                      ) > (
                          select count(s3.id) from AttendanceSession s3
                          where s3.courseClass.id = c.id
                            and s3.status = vn.edu.uit.edulens.entity.enums.SessionStatus.CLOSED
                            and ((s3.occurrenceKey is null and m.joinedAt <= s3.createdAt)
                                 or (s3.occurrenceKey is not null and exists (select 1 from AttendanceRecord eligible
                                     where eligible.session.id = s3.id and eligible.student.id = m.student.id)))
                      )
                    """
    )
    Page<HighAbsenceStudentProjection> findHighAbsenceStudents(
            @Param("activeClassIds") Collection<UUID> activeClassIds,
            @Param("pattern") String pattern,
            Pageable pageable
    );

    interface HighAbsenceStudentProjection {
        UUID getStudentId();
        String getFullName();
        String getEmail();
        String getStudentCode();
        UUID getClassId();
        String getClassCode();
        String getClassName();
        String getSemester();
        long getPresentCount();
        long getEligibleSessionCount();
    }
}
