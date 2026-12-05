package vn.edu.uit.edulens.repository;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import vn.edu.uit.edulens.entity.StoredFile;

import java.util.Optional;

public interface StoredFileRepository extends JpaRepository<StoredFile, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select f from StoredFile f where f.storageKey = :storageKey")
    Optional<StoredFile> findForUpdate(String storageKey);
}
