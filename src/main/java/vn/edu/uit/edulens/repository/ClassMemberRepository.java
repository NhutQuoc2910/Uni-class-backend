package vn.edu.uit.edulens.repository;

import java.util.Collection;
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

    @EntityGraph(attributePaths = "student")
    List<ClassMember> findWithStudentByCourseClassIdIn(Collection<UUID> classIds);
}
