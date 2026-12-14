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
import vn.edu.uit.edulens.entity.Material;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

@Repository
public interface MaterialRepository extends JpaRepository<Material, UUID>, JpaSpecificationExecutor<Material> {
    @Query(value = """
            SELECT * FROM materials
            WHERE file_url = :url
              AND file_url LIKE '/api/v1/storage/files/materials/%'
              AND upper(trim(coalesce(file_type, ''))) NOT IN ('ANNOUNCEMENT', 'URGENT_ANNOUNCEMENT')
            """, nativeQuery = true)
    List<Material> findManagedFilesByUrl(@Param("url") String url);

    @Query("select m.courseClass.id from Material m where m.id = :id")
    java.util.Optional<UUID> findClassId(UUID id);

    List<Material> findByCourseClassIdOrderByCreatedAtDesc(UUID classId);
    long countByCourseClassId(UUID classId);
    long countByCourseClassIdIn(Collection<UUID> classIds);

    @Override
    @EntityGraph(attributePaths = {"courseClass", "courseClass.lecturer"})
    Page<Material> findAll(Specification<Material> spec, Pageable pageable);

    @Query("""
            select count(m.id) as totalCount,
                   coalesce(sum(case when upper(trim(coalesce(m.fileType, ''))) in ('ANNOUNCEMENT', 'URGENT_ANNOUNCEMENT') then 1L else 0L end), 0L) as announcementCount,
                   coalesce(sum(case when upper(trim(coalesce(m.fileType, ''))) = 'URGENT_ANNOUNCEMENT' then 1L else 0L end), 0L) as urgentAnnouncementCount
            from Material m
            where m.courseClass.id in :classIds
            """)
    MaterialCategoryStats summarizeCategoriesByClassIds(@Param("classIds") Collection<UUID> classIds);

    interface MaterialCategoryStats {
        long getTotalCount();
        long getAnnouncementCount();
        long getUrgentAnnouncementCount();
    }
}
