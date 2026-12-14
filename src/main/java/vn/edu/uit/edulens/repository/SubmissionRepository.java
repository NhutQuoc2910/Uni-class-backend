package vn.edu.uit.edulens.repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vn.edu.uit.edulens.dto.response.admin.AdminPublishedGradeItem;
import vn.edu.uit.edulens.entity.Submission;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface SubmissionRepository extends JpaRepository<Submission, UUID> {
    @EntityGraph(attributePaths = "assignment.courseClass")
    List<Submission> findAllByFileUrl(String fileUrl);

    List<Submission> findByAssignmentId(UUID assignmentId);
    @EntityGraph(attributePaths = "student")
    List<Submission> findWithStudentByAssignmentId(UUID assignmentId);
    Optional<Submission> findByAssignmentIdAndStudentId(UUID assignmentId, UUID studentId);
    boolean existsByAssignmentIdAndStudentId(UUID assignmentId, UUID studentId);
    boolean existsByAssignmentIdAndScoreIsNull(UUID assignmentId);
    boolean existsByAssignmentId(UUID assignmentId);
    long countByFileUrlNot(String fileUrl);

    @Query("""
            select new vn.edu.uit.edulens.dto.response.admin.AdminPublishedGradeItem(
                a.id, a.title, u.id, u.studentId, u.fullName, s.score, s.feedback, s.submittedAt)
            from Submission s
            join s.assignment a
            join s.student u
            where a.courseClass.id = :classId and s.score is not null
              and (:studentId is null or u.id = :studentId)
              and (:search is null or lower(u.fullName) like :search escape '!'
                   or lower(u.studentId) like :search escape '!')
            order by a.id, u.id
            """)
    Page<AdminPublishedGradeItem> findPublishedGrades(UUID classId, UUID studentId, String search, Pageable page);

    @Query("""
            select s.assignment.id as assignmentId,
                   coalesce(sum(case when s.fileUrl <> :placeholder then 1L else 0L end), 0L) as actualCount,
                   coalesce(sum(case when s.fileUrl <> :placeholder and s.score is not null then 1L else 0L end), 0L) as gradedFileCount,
                   coalesce(sum(case when s.fileUrl = :placeholder and s.score is not null then 1L else 0L end), 0L) as directGradedCount,
                   coalesce(sum(case when s.fileUrl <> :placeholder and m.id is not null then 1L else 0L end), 0L) as enrolledCount,
                   coalesce(sum(case when s.fileUrl <> :placeholder and m.id is not null and s.submittedAt is not null and s.assignment.deadline is not null and s.submittedAt <= s.assignment.deadline then 1L else 0L end), 0L) as onTimeCount,
                   coalesce(sum(case when s.score is not null then 1L else 0L end), 0L) as scoredCount,
                   coalesce(sum(case when s.score is not null then s.score else 0.0 end), 0.0) as scoreSum
            from Submission s
            left join ClassMember m on m.courseClass.id = s.assignment.courseClass.id and m.student.id = s.student.id
            where s.assignment.id in :assignmentIds
            group by s.assignment.id
            """)
    List<AssignmentSubmissionAgg> summarizeByAssignmentIds(
            @Param("assignmentIds") Collection<UUID> assignmentIds,
            @Param("placeholder") String placeholder
    );

    interface AssignmentSubmissionAgg {
        UUID getAssignmentId();
        long getActualCount();
        long getGradedFileCount();
        long getDirectGradedCount();
        long getEnrolledCount();
        long getOnTimeCount();
        long getScoredCount();
        double getScoreSum();
    }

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
