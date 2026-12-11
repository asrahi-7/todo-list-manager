package com.nova.todomanager.controller;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.model.AppUser;
import com.nova.todomanager.model.Priority;
import com.nova.todomanager.model.TaskStatus;
import com.nova.todomanager.service.AuthService;
import com.nova.todomanager.service.TodoService;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/todos")
public class TodoController {

    private final AuthService authService;
    private final TodoService todoService;

    public TodoController(AuthService authService, TodoService todoService) {
        this.authService = authService;
        this.todoService = todoService;
    }

    /**
     * List tasks with optional combined filters:
     * ?status=PENDING|IN_PROGRESS|COMPLETED &category=Study &priority=HIGH
     * &tagId=3 &search=keyword &sort=dueDate|priority|created
     */
    @GetMapping
    public List<Dtos.TodoResponse> list(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestParam(required = false) TaskStatus status,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) Priority priority,
            @RequestParam(required = false) Long tagId,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String sort) {
        AppUser user = authService.requireUser(auth);
        return todoService.list(user, status, category, priority, tagId, search, sort);
    }

    /** Paginated list (same filters, plus ?page=0&size=5). */
    @GetMapping("/paged")
    public Dtos.PageResponse<Dtos.TodoResponse> listPaged(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestParam(required = false) TaskStatus status,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) Priority priority,
            @RequestParam(required = false) Long tagId,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String sort,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "5") int size) {
        AppUser user = authService.requireUser(auth);
        return todoService.listPaged(user, status, category, priority, tagId, search, sort, page, size);
    }

    @GetMapping("/stats")
    public Dtos.StatsResponse stats(
            @RequestHeader(value = "Authorization", required = false) String auth) {
        AppUser user = authService.requireUser(auth);
        return todoService.stats(user);
    }

    @GetMapping("/categories")
    public List<String> categories(
            @RequestHeader(value = "Authorization", required = false) String auth) {
        AppUser user = authService.requireUser(auth);
        return todoService.categories(user);
    }

    /** Overdue / due today / next 7 days. */
    @GetMapping("/reminders")
    public Dtos.RemindersResponse reminders(
            @RequestHeader(value = "Authorization", required = false) String auth) {
        AppUser user = authService.requireUser(auth);
        return todoService.reminders(user);
    }

    /** Tasks grouped by due date. */
    @GetMapping("/calendar")
    public List<Dtos.CalendarDayResponse> calendar(
            @RequestHeader(value = "Authorization", required = false) String auth) {
        AppUser user = authService.requireUser(auth);
        return todoService.calendar(user);
    }

    /** Downloads the owner's tasks as a CSV file. */
    @GetMapping("/export.csv")
    public ResponseEntity<byte[]> exportCsv(
            @RequestHeader(value = "Authorization", required = false) String auth) {
        AppUser user = authService.requireUser(auth);
        byte[] body = todoService.exportCsv(user).getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"my-todos.csv\"")
                .body(body);
    }

    @PostMapping
    public ResponseEntity<Dtos.TodoResponse> create(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @Valid @RequestBody Dtos.TodoRequest request) {
        AppUser user = authService.requireUser(auth);
        return ResponseEntity.status(HttpStatus.CREATED).body(todoService.create(user, request));
    }

    @PutMapping("/{id}")
    public Dtos.TodoResponse update(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @PathVariable Long id,
            @Valid @RequestBody Dtos.TodoRequest request) {
        AppUser user = authService.requireUser(auth);
        return todoService.update(user, id, request);
    }

    @PostMapping("/{id}/toggle")
    public Dtos.TodoResponse toggle(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @PathVariable Long id) {
        AppUser user = authService.requireUser(auth);
        return todoService.toggle(user, id);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Map<String, String>> delete(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @PathVariable Long id) {
        AppUser user = authService.requireUser(auth);
        todoService.delete(user, id);
        return ResponseEntity.ok(Map.of("message", "Task deleted"));
    }

    /* ---------------- steps (subtasks) ---------------- */

    @PostMapping("/{id}/steps")
    public ResponseEntity<Dtos.TodoResponse> addStep(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @PathVariable Long id,
            @Valid @RequestBody com.nova.todomanager.dto.StepRequest request) {
        AppUser user = authService.requireUser(auth);
        return ResponseEntity.status(HttpStatus.CREATED).body(todoService.addStep(user, id, request));
    }

    @PutMapping("/{id}/steps/{stepId}")
    public Dtos.TodoResponse updateStep(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @PathVariable Long id,
            @PathVariable Long stepId,
            @Valid @RequestBody com.nova.todomanager.dto.StepRequest request) {
        AppUser user = authService.requireUser(auth);
        return todoService.updateStep(user, id, stepId, request);
    }

    @DeleteMapping("/{id}/steps/{stepId}")
    public Dtos.TodoResponse deleteStep(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @PathVariable Long id,
            @PathVariable Long stepId) {
        AppUser user = authService.requireUser(auth);
        return todoService.deleteStep(user, id, stepId);
    }

    @PostMapping("/{id}/steps/{stepId}/toggle")
    public Dtos.TodoResponse toggleStep(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @PathVariable Long id,
            @PathVariable Long stepId) {
        AppUser user = authService.requireUser(auth);
        return todoService.toggleStep(user, id, stepId);
    }
}
