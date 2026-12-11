package com.nova.todomanager.repository;

import com.nova.todomanager.model.Tag;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

/** Tags are always fetched per owner. */
public interface TagRepository extends JpaRepository<Tag, Long> {

    List<Tag> findByOwnerIdOrderByNameAsc(Long ownerId);

    Optional<Tag> findByIdAndOwnerId(Long id, Long ownerId);

    boolean existsByOwnerIdAndNameIgnoreCase(Long ownerId, String name);

    /** How many of the owner's tasks carry this tag. */
    @Query("select count(t) from TodoItem t join t.tags tag where tag.id = :tagId")
    long countTasksWithTag(@Param("tagId") Long tagId);

    /** Removes the tag from every task before the tag row itself is deleted. */
    @Modifying
    @Query(value = "delete from todo_tags where tag_id = :tagId", nativeQuery = true)
    void unlinkFromAllTasks(@Param("tagId") Long tagId);

    void deleteByOwnerId(Long ownerId);
}
