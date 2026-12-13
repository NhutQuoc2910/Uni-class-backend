package vn.edu.uit.edulens.repository;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import vn.edu.uit.edulens.entity.Semester;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SemesterRepository extends JpaRepository<Semester, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Semester s where s.id = :id")
    Optional<Semester> findForUpdateById(UUID id);

    @Query("""
            select s.id from Semester s where s.status <> ARCHIVED and s.autoArchiveAt <= :now
            order by s.id
            """)
    List<UUID> findDueForArchive(Instant now);

    @Query("""
            select s.id from Semester s where s.status = UPCOMING and s.startDate <= :today and s.autoArchiveAt > :now
            order by s.id
            """)
    List<UUID> findStartingBeforeArchive(LocalDate today, Instant now);

    @Query(value = "select normalize_semester_name(:name)", nativeQuery = true)
    String normalizeName(String name);

    @Query("select s from Semester s where lower(s.name) = lower(:name)")
    Optional<Semester> findByNormalizedName(String name);
}
