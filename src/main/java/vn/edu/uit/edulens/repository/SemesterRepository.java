package vn.edu.uit.edulens.repository;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import vn.edu.uit.edulens.entity.Semester;

import java.util.Optional;
import java.util.UUID;

public interface SemesterRepository extends JpaRepository<Semester, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Semester s where s.id = :id")
    Optional<Semester> findForUpdateById(UUID id);

    @Query(value = "select normalize_semester_name(:name)", nativeQuery = true)
    String normalizeName(String name);

    @Query("select s from Semester s where lower(s.name) = lower(:name)")
    Optional<Semester> findByNormalizedName(String name);
}
