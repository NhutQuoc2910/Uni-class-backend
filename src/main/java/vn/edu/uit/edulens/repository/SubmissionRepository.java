package vn.edu.uit.edulens.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vn.edu.uit.edulens.entity.Submission;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface SubmissionRepository extends JpaRepository<Submission, UUID> {
    List<Submission> findByAssignmentId(UUID assignmentId);
    Optional<Submission> findByAssignmentIdAndStudentId(UUID assignmentId, UUID studentId);
    boolean existsByAssignmentIdAndStudentId(UUID assignmentId, UUID studentId);
    boolean existsByAssignmentIdAndScoreIsNull(UUID assignmentId);
    boolean existsByAssignmentId(UUID assignmentId);
    long countByFileUrlNot(String fileUrl);

    @Query("select count(s) from Submission s where s.assignment.courseClass.id in :classIds and s.fileUrl <> :placeholder")
    long countActualSubmissionsByClassIds(@Param("classIds") Collection<UUID> classIds, @Param("placeholder") String placeholder);

    @Query("select count(s) from Submission s where s.assignment.courseClass.id in :classIds and s.fileUrl <> :placeholder and s.score is not null")
    long countGradedActualSubmissionsByClassIds(@Param("classIds") Collection<UUID> classIds, @Param("placeholder") String placeholder);

    @Query("select count(s) from Submission s where s.assignment.courseClass.id in :classIds and s.fileUrl = :placeholder and s.score is not null")
    long countDirectGradedByClassIds(@Param("classIds") Collection<UUID> classIds, @Param("placeholder") String placeholder);

    @Query("""
            select count(s) as enrolledCount,
                   coalesce(sum(case when s.submittedAt is not null and s.assignment.deadline is not null and s.submittedAt <= s.assignment.deadline then 1 else 0 end), 0) as onTimeCount
            from Submission s
            join ClassMember m on m.courseClass.id = s.assignment.courseClass.id and m.student.id = s.student.id
            where s.assignment.courseClass.id in :classIds
              and s.fileUrl <> :placeholder
            """)
    EnrolledSubmissionStats summarizeEnrolledActualSubmissionsByClassIds(
            @Param("classIds") Collection<UUID> classIds,
            @Param("placeholder") String placeholder
    );

    interface EnrolledSubmissionStats {
        Long getEnrolledCount();
        Long getOnTimeCount();
    }
}
