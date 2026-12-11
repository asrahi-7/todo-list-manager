package com.nova.todomanager.controller;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.model.AppUser;
import com.nova.todomanager.service.AuthService;
import com.nova.todomanager.service.TagService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/tags")
public class TagController {

    private final AuthService authService;
    private final TagService tagService;

    public TagController(AuthService authService, TagService tagService) {
        this.authService = authService;
        this.tagService = tagService;
    }

    @GetMapping
    public List<Dtos.TagResponse> list(
            @RequestHeader(value = "Authorization", required = false) String auth) {
        AppUser user = authService.requireUser(auth);
        return tagService.list(user);
    }

    @PostMapping
    public ResponseEntity<Dtos.TagResponse> create(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @Valid @RequestBody Dtos.TagRequest request) {
        AppUser user = authService.requireUser(auth);
        return ResponseEntity.status(HttpStatus.CREATED).body(tagService.create(user, request));
    }

    @PutMapping("/{id}")
    public Dtos.TagResponse update(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @PathVariable Long id,
            @Valid @RequestBody Dtos.TagRequest request) {
        AppUser user = authService.requireUser(auth);
        return tagService.update(user, id, request);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Map<String, String>> delete(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @PathVariable Long id) {
        AppUser user = authService.requireUser(auth);
        tagService.delete(user, id);
        return ResponseEntity.ok(Map.of("message", "Tag deleted"));
    }
}
