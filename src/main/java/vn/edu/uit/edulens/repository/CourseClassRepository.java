package vn.edu.uit.edulens.repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import vn.edu.uit.edulens.entity.CourseClass;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface CourseClassRepository extends JpaRepository<CourseClass, UUID>, JpaSpecificationExecutor<CourseClass> {
    Optional<CourseClass> findByInviteCode(String inviteCode);
    List<CourseClass> findByLecturerId(UUID lecturerId);
    boolean existsByInviteCode(String inviteCode);
    @Override
    @EntityGraph(attributePaths = "lecturer")
    Page<CourseClass> findAll(Specification<CourseClass> specification, Pageable pageable);

    @Query("select distinct c.semester from CourseClass c order by c.semester desc")
    List<String> findAvailableSemesters();
}
