package com.nova.todomanager.controller;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.model.AppUser;
import com.nova.todomanager.service.AuthService;
import com.nova.todomanager.service.SearchService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Global search: one keyword across the user's tasks and notes. */
@RestController
@RequestMapping("/api/search")
public class SearchController {

    private final AuthService authService;
    private final SearchService searchService;

    public SearchController(AuthService authService, SearchService searchService) {
        this.authService = authService;
        this.searchService = searchService;
    }

    @GetMapping
    public Dtos.SearchResponse search(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestParam(required = false) String q) {
        AppUser user = authService.requireUser(auth);
        return searchService.search(user, q);
    }
}
