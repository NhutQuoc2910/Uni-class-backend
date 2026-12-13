package vn.edu.uit.edulens.repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vn.edu.uit.edulens.entity.Assignment;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface AssignmentRepository extends JpaRepository<Assignment, UUID>, JpaSpecificationExecutor<Assignment> {
    @EntityGraph(attributePaths = "courseClass")
    List<Assignment> findAllByAttachmentUrl(String attachmentUrl);

    List<Assignment> findByCourseClassIdOrderByDeadlineAsc(UUID classId);
    List<Assignment> findByCourseClassIdAndDeadlineAfterOrderByDeadlineAsc(UUID classId, Instant now);
    long countByCourseClassIdAndDeadlineAfter(UUID classId, Instant now);
    long countByCourseClassId(UUID classId);

    @Override
    @EntityGraph(attributePaths = {"courseClass", "courseClass.lecturer"})
    Page<Assignment> findAll(Specification<Assignment> spec, Pageable pageable);

    @EntityGraph(attributePaths = {"courseClass", "courseClass.lecturer"})
    Optional<Assignment> findWithClassAndLecturerById(UUID id);

    @Query("select a.courseClass.id from Assignment a where a.id = :assignmentId")
    Optional<UUID> findClassIdByAssignmentId(UUID assignmentId);

    @Query("select a.id as id, a.courseClass.id as classId, a.deadline as deadline, a.createdAt as createdAt from Assignment a where a.courseClass.id in :classIds")
    List<AssignmentSummary> findSummariesByCourseClassIdIn(@Param("classIds") Collection<UUID> classIds);

    interface AssignmentSummary {
        UUID getId();
        UUID getClassId();
        Instant getDeadline();
        Instant getCreatedAt();
    }
}
