package com.nova.todomanager.service;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.exception.ApiException;
import com.nova.todomanager.model.ActivityAction;
import com.nova.todomanager.model.AppUser;
import com.nova.todomanager.model.Note;
import com.nova.todomanager.model.Priority;
import com.nova.todomanager.model.Recurrence;
import com.nova.todomanager.model.Tag;
import com.nova.todomanager.model.TaskStatus;
import com.nova.todomanager.model.TodoItem;
import com.nova.todomanager.repository.NoteRepository;
import com.nova.todomanager.repository.TagRepository;
import com.nova.todomanager.repository.TodoRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Imports browser-side guest data into a real account.
 *
 * Order matters: tags first (so todos can attach them by name), then
 * todos, then notes. Collections in use: a Map from lower-cased tag
 * name to the Tag entity makes de-duplication a single lookup.
 */
@Service
public class GuestClaimServiceImpl implements GuestClaimService {

    /** Safety caps so one claim cannot flood the database. */
    static final int MAX_TAGS = 200;
    static final int MAX_TODOS = 500;
    static final int MAX_NOTES = 500;

    private final TodoRepository todoRepository;
    private final NoteRepository noteRepository;
    private final TagRepository tagRepository;
    private final ActivityService activityService;

    public GuestClaimServiceImpl(TodoRepository todoRepository, NoteRepository noteRepository,
                                 TagRepository tagRepository, ActivityService activityService) {
        this.todoRepository = todoRepository;
        this.noteRepository = noteRepository;
        this.tagRepository = tagRepository;
        this.activityService = activityService;
    }

    @Override
    @Transactional
    public Dtos.GuestClaimResponse claim(AppUser owner, Dtos.GuestClaimRequest request) {
        List<Dtos.GuestTagRequest> guestTags = safe(request == null ? null : request.tags());
        List<Dtos.GuestTodoRequest> guestTodos = safe(request == null ? null : request.todos());
        List<Dtos.GuestNoteRequest> guestNotes = safe(request == null ? null : request.notes());
        if (guestTags.size() > MAX_TAGS || guestTodos.size() > MAX_TODOS || guestNotes.size() > MAX_NOTES) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "Too much guest data in one claim (max " + MAX_TODOS + " tasks)");
        }

        // 1) Tags: reuse the user's existing tag when the name matches.
        Map<String, Tag> byName = new HashMap<>();
        for (Tag existing : tagRepository.findByOwnerIdOrderByNameAsc(owner.getId())) {
            byName.put(existing.getName().toLowerCase(), existing);
        }
        int importedTags = 0;
        for (Dtos.GuestTagRequest gt : guestTags) {
            if (gt == null || gt.name() == null || gt.name().isBlank()) {
                continue;
            }
            String key = gt.name().trim().toLowerCase();
            if (!byName.containsKey(key)) {
                Tag saved = tagRepository.save(new Tag(gt.name(), gt.color(), owner));
                byName.put(key, saved);
                importedTags++;
            }
        }

        // 2) Todos: keep every field the guest had.
        int importedTodos = 0;
        for (Dtos.GuestTodoRequest g : guestTodos) {
            if (g == null || g.title() == null || g.title().isBlank()) {
                continue;
            }
            TodoItem item = new TodoItem(g.title().trim(),
                    blankToNull(g.description()), g.category(), g.dueDate(),
                    g.priority() == null ? Priority.MEDIUM : g.priority(), owner);
            item.setStatus(g.status() == null ? TaskStatus.PENDING : g.status());
            item.setRecurrence(g.recurrence() == null ? Recurrence.NONE : g.recurrence());
            item.setReminderAt(g.reminderAt());
            item.setReminderNotified(false);
            if (item.isRecurring()) {
                item.setSeriesId(java.util.UUID.randomUUID().toString());
            }
            Set<Tag> tags = new HashSet<>();
            for (String name : safe(g.tagNames())) {
                if (name == null) {
                    continue;
                }
                Tag tag = byName.get(name.trim().toLowerCase());
                if (tag == null) {
                    // Tag named on a todo but missing from the tag list: create it.
                    tag = tagRepository.save(new Tag(name, null, owner));
                    byName.put(name.trim().toLowerCase(), tag);
                    importedTags++;
                }
                tags.add(tag);
            }
            item.setTags(tags);
            // Steps keep their titles, times and checked states.
            int stepOrder = 0;
            for (com.nova.todomanager.dto.StepRequest gs : safe(g.steps())) {
                if (gs == null || gs.title() == null || gs.title().isBlank()) {
                    continue;
                }
                com.nova.todomanager.model.Step step = new com.nova.todomanager.model.Step(
                        gs.title().trim(), parseStepTime(gs.time()), stepOrder++, item);
                step.setDone(gs.done() != null && gs.done());
                item.getSteps().add(step);
            }
            item.syncStatusWithSteps();
            todoRepository.save(item);
            importedTodos++;
        }

        // 3) Notes. The browser encrypts guest notes with the
        // account's notes key before claiming, so they normally
        // arrive as ciphertext. Plaintext is accepted only for
        // accounts whose encryption is not set up yet (the browser
        // migrates those notes right after setup).
        int importedNotes = 0;
        for (Dtos.GuestNoteRequest gn : guestNotes) {
            if (gn == null) {
                continue;
            }
            if (gn.encrypted()) {
                boolean validCipher = owner.hasNotesKeys()
                        && gn.keyVersion() == owner.getCurrentKeyVersion()
                        && !isBlank(gn.encryptedTitle()) && !isBlank(gn.titleIv())
                        && !isBlank(gn.encryptedContent()) && !isBlank(gn.contentIv());
                if (!validCipher) {
                    continue; // stale key or broken payload: skip, never store junk
                }
                Note note = new Note(null, null, owner);
                note.applyCiphertext(gn.encryptedTitle(), gn.titleIv(),
                        gn.encryptedContent(), gn.contentIv(), gn.keyVersion());
                noteRepository.save(note);
                importedNotes++;
            } else if (gn.title() != null && !gn.title().isBlank() && !owner.hasNotesKeys()) {
                noteRepository.save(new Note(gn.title().trim(), blankToNull(gn.content()), owner));
                importedNotes++;
            }
        }

        if (importedTodos + importedNotes + importedTags > 0) {
            activityService.log(owner, ActivityAction.GUEST_DATA_CLAIMED,
                    "Saved guest data to the account (" + importedTodos + " tasks, "
                            + importedNotes + " notes, " + importedTags + " tags)");
        }
        String message = importedTodos + importedNotes == 0
                ? "No guest data to import"
                : "Guest data saved to your account: " + importedTodos + " task(s), "
                + importedNotes + " note(s)";
        return new Dtos.GuestClaimResponse(importedTags, importedTodos, importedNotes, message);
    }

    private static <T> List<T> safe(List<T> list) {
        return list == null ? List.of() : list;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    /** "HH:mm" or null; a malformed guest time is simply dropped. */
    private static java.time.LocalTime parseStepTime(String time) {
        if (time == null || time.isBlank()) {
            return null;
        }
        try {
            return java.time.LocalTime.parse(time.trim(),
                    java.time.format.DateTimeFormatter.ofPattern("HH:mm"));
        } catch (java.time.format.DateTimeParseException e) {
            return null;
        }
    }
}
