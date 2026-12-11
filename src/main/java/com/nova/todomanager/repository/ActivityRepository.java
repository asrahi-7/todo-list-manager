package com.nova.todomanager.repository;

import com.nova.todomanager.model.ActivityLog;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/** Read/write access to the activity (audit) log, newest first. */
public interface ActivityRepository extends JpaRepository<ActivityLog, Long> {

    List<ActivityLog> findByActorIdOrderByIdDesc(Long actorId, Pageable pageable);

    List<ActivityLog> findAllByOrderByIdDesc(Pageable pageable);

    void deleteByActorId(Long actorId);
}
