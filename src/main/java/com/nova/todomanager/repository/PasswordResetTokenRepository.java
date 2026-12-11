package com.nova.todomanager.repository;

import com.nova.todomanager.model.PasswordResetToken;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/** Interface: Spring Data generates the SQL implementation at runtime. */
public interface PasswordResetTokenRepository extends JpaRepository<PasswordResetToken, Long> {

    /** Tokens are looked up by their SHA-256 hash, never by plain value. */
    Optional<PasswordResetToken> findByTokenHash(String tokenHash);

    /** Used when an admin deletes an account (foreign-key cleanup). */
    void deleteByUserId(Long userId);
}
