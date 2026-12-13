package vn.edu.uit.edulens.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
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
    Optional<User> findByEmail(String email);
    Optional<User> findByPhone(String phone);
    Optional<User> findByEmailOrPhone(String email, String phone);
    Optional<User> findByStudentIdAndRoleAndStatus(String studentId, Role role, UserStatus status);
    boolean existsByAvatarUrl(String avatarUrl);
    boolean existsByEmail(String email);
    boolean existsByPhone(String phone);
    long countByRole(Role role);
    long countByRoleIn(Collection<Role> roles);
    long countByRoleInAndStatus(Collection<Role> roles, UserStatus status);

    @Query("select u.createdAt from User u where u.role in :roles and u.createdAt >= :since")
    List<Instant> findCreatedAtByRoleInAndCreatedAtGreaterThanEqual(
            @Param("roles") Collection<Role> roles,
            @Param("since") Instant since
    );
}
