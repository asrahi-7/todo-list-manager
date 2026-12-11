package com.nova.todomanager.controller;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.model.AppUser;
import com.nova.todomanager.service.ActivityService;
import com.nova.todomanager.service.AuthService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** The logged-in user's own activity history. */
@RestController
@RequestMapping("/api/activity")
public class ActivityController {

    private final AuthService authService;
    private final ActivityService activityService;

    public ActivityController(AuthService authService, ActivityService activityService) {
        this.authService = authService;
        this.activityService = activityService;
    }

    @GetMapping
    public List<Dtos.ActivityResponse> myActivity(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestParam(defaultValue = "30") int limit) {
        AppUser user = authService.requireUser(auth);
        return activityService.recentForUser(user, limit);
    }
}
