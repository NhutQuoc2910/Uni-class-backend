package vn.edu.uit.edulens.repository;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.entity.enums.UserStatus;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface UserRepository extends JpaRepository<User, UUID>, JpaSpecificationExecutor<User> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :id")
    Optional<User> findForUpdateById(@Param("id") UUID id);

    // Use a lock compatible with foreign-key checks while serializing changes to account status.
    @Query(value = """
            SELECT id FROM users
            WHERE id = :id AND role = :role AND status = 'ACTIVE' AND archived_at IS NULL
            FOR NO KEY UPDATE
            """, nativeQuery = true)
    Optional<UUID> lockActiveClassAccount(@Param("id") UUID id, @Param("role") String role);

    @Query(value = """
            SELECT id FROM users
            WHERE id = :id AND role = 'ROLE_LECTURER' AND archived_at IS NULL
            FOR NO KEY UPDATE
            """, nativeQuery = true)
    Optional<UUID> lockUnarchivedLecturer(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.email = :email")
    Optional<User> findForUpdateByEmail(@Param("email") String email);

    Optional<User> findByEmail(String email);
    Optional<User> findByPhone(String phone);
    Optional<User> findByEmailOrPhone(String email, String phone);
    Optional<User> findByStudentIdAndRoleAndStatus(String studentId, Role role, UserStatus status);
    boolean existsByAvatarUrl(String avatarUrl);
    boolean existsByEmail(String email);
    boolean existsByPhone(String phone);
    long countByRole(Role role);
    long countByRoleIn(Collection<Role> roles);
    long countByRoleAndArchivedAtIsNull(Role role);
    long countByRoleInAndStatusAndArchivedAtIsNull(Collection<Role> roles, UserStatus status);

    @Query("select u.createdAt from User u where u.role in :roles and u.archivedAt is null and u.createdAt >= :since")
    List<Instant> findUnarchivedCreatedAtByRoleSince(
            @Param("roles") Collection<Role> roles,
            @Param("since") Instant since
    );
}
