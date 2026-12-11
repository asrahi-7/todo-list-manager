package com.nova.todomanager.repository;

import com.nova.todomanager.model.AccountStatus;
import com.nova.todomanager.model.AppUser;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/** Interface: Spring Data generates the SQL implementation at runtime. */
public interface UserRepository extends JpaRepository<AppUser, Long> {
    Optional<AppUser> findByUsername(String username);

    boolean existsByUsername(String username);

    boolean existsByEmail(String email);

    Optional<AppUser> findByEmail(String email);

    /** One-time post-registration notes-key upload (token hash lookup). */
    Optional<AppUser> findByKeySetupTokenHash(String keySetupTokenHash);

    /** Users who chose this person as trusted contact (cleanup on delete). */
    List<AppUser> findByTrustedContactId(Long trustedContactId);

    /** Clear trusted-contact pointers to a deleted user. */
    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.data.jpa.repository.Query(
            "update AppUser u set u.trustedContactId = null where u.trustedContactId = :userId")
    void clearTrustedContact(@org.springframework.data.repository.query.Param("userId") Long userId);

    /** Users in one account state, oldest first (e.g. the approval queue). */
    List<AppUser> findByStatusOrderByIdAsc(AccountStatus status);

    long countByStatus(AccountStatus status);

    /** Used by the "keep at least one admin" safety guard. */
    long countByRole(com.nova.todomanager.model.Role role);
}
