package com.nova.todomanager.controller;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.model.AppUser;
import com.nova.todomanager.service.AuthService;
import com.nova.todomanager.service.NoteService;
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
@RequestMapping("/api/notes")
public class NoteController {

    private final AuthService authService;
    private final NoteService noteService;
    private final com.nova.todomanager.service.NotesKeyService notesKeyService;

    public NoteController(AuthService authService, NoteService noteService,
                          com.nova.todomanager.service.NotesKeyService notesKeyService) {
        this.authService = authService;
        this.noteService = noteService;
        this.notesKeyService = notesKeyService;
    }

    @GetMapping
    public List<Dtos.NoteResponse> list(
            @RequestHeader(value = "Authorization", required = false) String auth) {
        AppUser user = authService.requireUser(auth);
        return noteService.list(user);
    }

    @PostMapping
    public ResponseEntity<Dtos.NoteResponse> create(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @Valid @RequestBody Dtos.NoteRequest request) {
        AppUser user = authService.requireUser(auth);
        return ResponseEntity.status(HttpStatus.CREATED).body(noteService.create(user, request));
    }

    @PutMapping("/{id}")
    public Dtos.NoteResponse update(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @PathVariable Long id,
            @Valid @RequestBody Dtos.NoteRequest request) {
        AppUser user = authService.requireUser(auth);
        return noteService.update(user, id, request);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Map<String, String>> delete(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @PathVariable Long id) {
        AppUser user = authService.requireUser(auth);
        noteService.delete(user, id);
        return ResponseEntity.ok(Map.of("message", "Note deleted"));
    }

    /**
     * The user's own explicit choice to delete their locked notes
     * (e.g. the encryption code is truly forgotten). Only works
     * while the notes are locked; the system never does this on
     * its own after an answer-only reset.
     */
    @DeleteMapping("/locked")
    public ResponseEntity<Map<String, Object>> deleteLocked(
            @RequestHeader(value = "Authorization", required = false) String auth) {
        AppUser user = authService.requireUser(auth);
        int deleted = notesKeyService.deleteLockedNotes(user);
        return ResponseEntity.ok(Map.of(
                "message", deleted + " locked note(s) deleted",
                "deleted", deleted));
    }
}
