package com.nova.todomanager.repository;

import com.nova.todomanager.model.TodoItem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

/** Every query is scoped by ownerId so a user can never see another user's tasks. */
public interface TodoRepository extends JpaRepository<TodoItem, Long> {

    List<TodoItem> findByOwnerIdOrderByIdDesc(Long ownerId);

    Optional<TodoItem> findByIdAndOwnerId(Long id, Long ownerId);

    /**
     * Does this recurring series already have an occurrence on that
     * date? Used to make "complete -> create next occurrence"
     * idempotent: repeated or rapid clicks never duplicate a day.
     */
    boolean existsByOwnerIdAndSeriesIdAndDueDate(Long ownerId, String seriesId,
                                                 java.time.LocalDate dueDate);

    /** Fallback for legacy rows without a series id: match by title + recurrence. */
    boolean existsByOwnerIdAndTitleAndRecurrenceAndDueDate(
            Long ownerId, String title,
            com.nova.todomanager.model.Recurrence recurrence, java.time.LocalDate dueDate);

    long countByOwnerId(Long ownerId);

    /** Clears tag links first so deleting a user cannot violate foreign keys. */
    @Modifying
    @Query(value = "delete from todo_tags where todo_id in (select id from todo_items where owner_id = :ownerId)",
            nativeQuery = true)
    void unlinkTagsByOwnerId(@Param("ownerId") Long ownerId);

    void deleteByOwnerId(Long ownerId);
}
