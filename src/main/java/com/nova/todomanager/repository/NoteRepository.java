package com.nova.todomanager.repository;

import com.nova.todomanager.model.Note;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/** Notes are always fetched per owner. */
public interface NoteRepository extends JpaRepository<Note, Long> {

    List<Note> findByOwnerIdOrderByIdDesc(Long ownerId);

    Optional<Note> findByIdAndOwnerId(Long id, Long ownerId);

    long countByOwnerId(Long ownerId);

    void deleteByOwnerId(Long ownerId);

    /** Encrypted notes (ciphertext only - the server cannot read them). */
    long countByOwnerIdAndEncryptedTrue(Long ownerId);

    /**
     * Removes every encrypted note of the owner. Used only when the
     * user themselves chooses to delete locked notes, and when a
     * lost-both reset completes (the encryption code is lost, so
     * those notes can never be opened again).
     */
    void deleteByOwnerIdAndEncryptedTrue(Long ownerId);
}
