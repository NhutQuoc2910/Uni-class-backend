package vn.edu.uit.edulens.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vn.edu.uit.edulens.entity.Assignment;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

@Repository
public interface AssignmentRepository extends JpaRepository<Assignment, UUID> {
    List<Assignment> findByCourseClassIdOrderByDeadlineAsc(UUID classId);
    List<Assignment> findByCourseClassIdAndDeadlineAfterOrderByDeadlineAsc(UUID classId, Instant now);
    long countByCourseClassIdAndDeadlineAfter(UUID classId, Instant now);
    long countByCourseClassId(UUID classId);

    @Query("select a.id as id, a.courseClass.id as classId, a.deadline as deadline, a.createdAt as createdAt from Assignment a where a.courseClass.id in :classIds")
    List<AssignmentSummary> findSummariesByCourseClassIdIn(@Param("classIds") Collection<UUID> classIds);

    interface AssignmentSummary {
        UUID getId();
        UUID getClassId();
        Instant getDeadline();
        Instant getCreatedAt();
    }
}
