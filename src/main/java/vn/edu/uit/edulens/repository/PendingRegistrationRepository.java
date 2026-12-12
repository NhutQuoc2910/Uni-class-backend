package vn.edu.uit.edulens.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import vn.edu.uit.edulens.entity.PendingRegistration;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface PendingRegistrationRepository
        extends JpaRepository<PendingRegistration, UUID> {

    // Serialize initial sends as well as updates: a new address has no row to lock yet.
    @org.springframework.data.jpa.repository.Query(value = """
            SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(:email, 64721))
            """, nativeQuery = true)
    int lockRegistrationEmail(@org.springframework.data.repository.query.Param("email") String email);

    Optional<PendingRegistration> findByEmail(String email);

    boolean existsByEmail(String email);

    void deleteByEmail(String email);

    void deleteByOtpExpiresAtBefore(Instant time);
}