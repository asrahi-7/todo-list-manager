package com.nova.todomanager.service;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.model.ActivityAction;
import com.nova.todomanager.model.ActivityLog;
import com.nova.todomanager.model.AppUser;
import com.nova.todomanager.repository.ActivityRepository;
import com.nova.todomanager.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Writes activity-log rows on a background thread pool
 * ("activity-*", multithreading): a user request returns as soon
 * as its real work is done and never waits for the audit entry.
 * The write loads the actor by id inside its own transaction, so
 * no detached entity crosses the thread boundary. With
 * app.async.enabled=false (tests) writes happen inline instead.
 */
@Service
public class ActivityServiceImpl implements ActivityService {

    private static final Logger log = LoggerFactory.getLogger(ActivityServiceImpl.class);

    private final ActivityRepository activityRepository;
    private final UserRepository userRepository;
    private final ObjectProvider<ActivityServiceImpl> self;
    private final boolean asyncEnabled;

    /** Synchronous constructor used by unit tests. */
    public ActivityServiceImpl(ActivityRepository activityRepository) {
        this.activityRepository = activityRepository;
        this.userRepository = null;
        this.self = null;
        this.asyncEnabled = false;
    }

    @Autowired
    public ActivityServiceImpl(ActivityRepository activityRepository,
                               UserRepository userRepository,
                               ObjectProvider<ActivityServiceImpl> self,
                               @Value("${app.async.enabled:true}") boolean asyncEnabled) {
        this.activityRepository = activityRepository;
        this.userRepository = userRepository;
        this.self = self;
        this.asyncEnabled = asyncEnabled;
    }

    @Override
    public void log(AppUser actor, ActivityAction action, String details) {
        if (actor == null || actor.getId() == null) {
            return;
        }
        if (asyncEnabled && self != null) {
            // Through the self proxy so @Async actually applies.
            self.getObject().logAsync(actor.getId(), action, details);
        } else {
            write(actor, action, details);
        }
    }

    /** Runs on an "activity-*" pool thread in its own transaction. */
    @Async("activityExecutor")
    @Transactional
    public void logAsync(Long actorId, ActivityAction action, String details) {
        try {
            AppUser actor = userRepository.findById(actorId).orElse(null);
            if (actor == null) {
                return; // account deleted before the audit write ran
            }
            activityRepository.save(new ActivityLog(actor, action, details));
        } catch (Exception e) {
            // An audit failure must never fail a user request.
            log.warn("Async activity write failed for actor {} action {}: {}",
                    actorId, action, e.getMessage());
        }
    }

    @Transactional
    public void write(AppUser actor, ActivityAction action, String details) {
        try {
            activityRepository.save(new ActivityLog(actor, action, details));
        } catch (Exception e) {
            log.warn("Activity write failed for actor {} action {}: {}",
                    actor.getId(), action, e.getMessage());
        }
    }

    @Override
    @Transactional(readOnly = true)
    public List<Dtos.ActivityResponse> recentForUser(AppUser user, int limit) {
        return activityRepository
                .findByActorIdOrderByIdDesc(user.getId(), PageRequest.of(0, safeLimit(limit)))
                .stream().map(Dtos.ActivityResponse::from).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<Dtos.ActivityResponse> recentAll(int limit) {
        return activityRepository
                .findAllByOrderByIdDesc(PageRequest.of(0, safeLimit(limit)))
                .stream().map(Dtos.ActivityResponse::from).toList();
    }

    private int safeLimit(int limit) {
        return limit <= 0 ? 30 : Math.min(limit, 200);
    }
}
