package vn.edu.uit.edulens.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import vn.edu.uit.edulens.entity.Material;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

@Repository
public interface MaterialRepository extends JpaRepository<Material, UUID> {
    List<Material> findByCourseClassIdOrderByCreatedAtDesc(UUID classId);
    long countByCourseClassId(UUID classId);
    long countByCourseClassIdIn(Collection<UUID> classIds);
    void deleteAllByCourseClassId(UUID classId);
}
