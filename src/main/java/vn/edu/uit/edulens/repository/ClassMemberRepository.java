package vn.edu.uit.edulens.repository;

import java.util.Collection;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vn.edu.uit.edulens.entity.ClassMember;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface ClassMemberRepository extends JpaRepository<ClassMember, UUID> {
    List<ClassMember> findByCourseClassId(UUID classId);

    @EntityGraph(attributePaths = "student")
    List<ClassMember> findWithStudentByCourseClassId(UUID classId);
    List<ClassMember> findByStudentId(UUID studentId);
    Optional<ClassMember> findByCourseClassIdAndStudentId(UUID classId, UUID studentId);
    boolean existsByCourseClassIdAndStudentId(UUID classId, UUID studentId);
    long countByCourseClassId(UUID classId);
    long countByStudentId(UUID studentId);

    @Query("SELECT DISTINCT cm.student.fcmToken FROM ClassMember cm WHERE cm.courseClass.id = :classId AND cm.student.fcmToken IS NOT NULL AND TRIM(cm.student.fcmToken) <> ''")
    List<String> findFcmTokensByCourseClassId(@Param("classId") UUID classId);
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
}
