package ru.mirea.blogplatform.backend.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import ru.mirea.blogplatform.backend.domain.UserAccount;

import java.util.Optional;
import java.util.UUID;

/** Persistence gateway for user accounts. */
public interface UserAccountRepository extends JpaRepository<UserAccount, UUID> {
    long countByRolesContaining(ru.mirea.blogplatform.backend.domain.Role role);
    Optional<UserAccount> findByEmailIgnoreCase(String email);
    boolean existsByEmailIgnoreCase(String email);
}
