package com.nova.todomanager.repository;

import com.nova.todomanager.model.ResetRequest;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/** Lost-both reset requests, always fetched per user or for queues. */
public interface ResetRequestRepository extends JpaRepository<ResetRequest, Long> {

    /** Newest request of one user (the active one, if any). */
    Optional<ResetRequest> findFirstByUserIdOrderByIdDesc(Long userId);

    /** Admin queue: every request, newest first. */
    List<ResetRequest> findAllByOrderByIdDesc();

    /** Rate limiting: how many requests a user created since a time. */
    long countByUserIdAndCreatedAtAfter(Long userId, LocalDateTime since);

    /** FK cleanup when an admin deletes an account. */
    void deleteByUserId(Long userId);
}
