package com.nova.todomanager.service;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.model.ActivityAction;
import com.nova.todomanager.model.ActivityLog;
import com.nova.todomanager.model.AppUser;
import com.nova.todomanager.repository.ActivityRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class ActivityServiceImpl implements ActivityService {

    private final ActivityRepository activityRepository;

    public ActivityServiceImpl(ActivityRepository activityRepository) {
        this.activityRepository = activityRepository;
    }

    @Override
    @Transactional
    public void log(AppUser actor, ActivityAction action, String details) {
        if (actor == null || actor.getId() == null) {
            return;
        }
        activityRepository.save(new ActivityLog(actor, action, details));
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
