package com.nova.todomanager.service;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.exception.ApiException;
import com.nova.todomanager.model.AppUser;
import com.nova.todomanager.model.Note;
import com.nova.todomanager.model.Priority;
import com.nova.todomanager.model.Recurrence;
import com.nova.todomanager.model.Role;
import com.nova.todomanager.model.Tag;
import com.nova.todomanager.model.TaskStatus;
import com.nova.todomanager.model.TodoItem;
import com.nova.todomanager.repository.NoteRepository;
import com.nova.todomanager.repository.TagRepository;
import com.nova.todomanager.repository.TodoRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Unit tests for the guest-data claim (browser data -> account). */
@ExtendWith(MockitoExtension.class)
class GuestClaimServiceImplTest {

    @Mock
    private TodoRepository todoRepository;
    @Mock
    private NoteRepository noteRepository;
    @Mock
    private TagRepository tagRepository;
    @Mock
    private ActivityService activityService;

    private GuestClaimServiceImpl service;
    private AppUser owner;

    @BeforeEach
    void setUp() {
        service = new GuestClaimServiceImpl(todoRepository, noteRepository, tagRepository, activityService);
        owner = new AppUser("rahi", "hash", "Rahi", Role.USER);
        try {
            java.lang.reflect.Field f = com.nova.todomanager.model.BaseEntity.class.getDeclaredField("id");
            f.setAccessible(true);
            f.set(owner, 5L);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        lenient().when(tagRepository.findByOwnerIdOrderByNameAsc(5L)).thenReturn(List.of());
        lenient().when(tagRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(todoRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(noteRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void claimImportsTodosNotesAndTags() {
        Dtos.GuestClaimRequest req = new Dtos.GuestClaimRequest(
                List.of(new Dtos.GuestTagRequest("Exam", "#e53935")),
                List.of(new Dtos.GuestTodoRequest("Revise OOP", "chapters 1-3", "Study",
                        LocalDate.of(2026, 12, 20), Priority.HIGH, TaskStatus.IN_PROGRESS,
                        Recurrence.WEEKLY, List.of("Exam"), null, null)),
                List.of(new Dtos.GuestNoteRequest("Ideas", "some text", false, null, null, null, null, 0)));

        Dtos.GuestClaimResponse r = service.claim(owner, req);

        assertEquals(1, r.importedTags());
        assertEquals(1, r.importedTodos());
        assertEquals(1, r.importedNotes());

        ArgumentCaptor<TodoItem> todoCaptor = ArgumentCaptor.forClass(TodoItem.class);
        verify(todoRepository).save(todoCaptor.capture());
        TodoItem saved = todoCaptor.getValue();
        assertEquals("Revise OOP", saved.getTitle());
        assertEquals(Priority.HIGH, saved.getPriority());
        assertEquals(TaskStatus.IN_PROGRESS, saved.getStatus());
        assertEquals(Recurrence.WEEKLY, saved.getRecurrence());
        assertEquals(LocalDate.of(2026, 12, 20), saved.getDueDate());
        assertEquals(1, saved.getTags().size());
        assertEquals(owner, saved.getOwner());

        ArgumentCaptor<Note> noteCaptor = ArgumentCaptor.forClass(Note.class);
        verify(noteRepository).save(noteCaptor.capture());
        assertEquals(owner, noteCaptor.getValue().getOwner());
    }

    @Test
    void claimPreservesStepsWithTimesAndCheckedState() {
        Dtos.GuestClaimRequest req = new Dtos.GuestClaimRequest(
                List.of(),
                List.of(new Dtos.GuestTodoRequest("Namaz", null, "Personal",
                        LocalDate.now(), Priority.HIGH, TaskStatus.IN_PROGRESS,
                        Recurrence.DAILY, List.of(),
                        List.of(new com.nova.todomanager.dto.StepRequest(null, "Fajr", "05:00", true),
                                new com.nova.todomanager.dto.StepRequest(null, "Dhuhr", "13:00", true),
                                new com.nova.todomanager.dto.StepRequest(null, "Isha", "20:00", false)), null)),
                List.of());

        Dtos.GuestClaimResponse r = service.claim(owner, req);

        assertEquals(1, r.importedTodos());
        ArgumentCaptor<TodoItem> captor = ArgumentCaptor.forClass(TodoItem.class);
        verify(todoRepository).save(captor.capture());
        TodoItem saved = captor.getValue();
        assertEquals(3, saved.stepsTotal());
        assertEquals(2, saved.stepsDone());
        assertEquals(TaskStatus.IN_PROGRESS, saved.getStatus());
        assertEquals(java.time.LocalTime.of(5, 0), saved.getSteps().get(0).getTimeOfDay());
        assertTrue(saved.getSeriesId() != null && !saved.getSeriesId().isBlank());
    }

    @Test
    void claimReusesExistingTagByName() {
        Tag existing = new Tag("exam", "#000000", owner);
        when(tagRepository.findByOwnerIdOrderByNameAsc(5L)).thenReturn(List.of(existing));

        Dtos.GuestClaimRequest req = new Dtos.GuestClaimRequest(
                List.of(new Dtos.GuestTagRequest("Exam", "#e53935")),
                List.of(new Dtos.GuestTodoRequest("Tagged", null, null, null,
                        null, null, null, List.of("EXAM"), null, null)),
                List.of());

        Dtos.GuestClaimResponse r = service.claim(owner, req);

        assertEquals(0, r.importedTags()); // de-duplicated, not recreated
        verify(tagRepository, times(0)).save(any());
        ArgumentCaptor<TodoItem> captor = ArgumentCaptor.forClass(TodoItem.class);
        verify(todoRepository).save(captor.capture());
        assertTrue(captor.getValue().getTags().contains(existing));
    }

    @Test
    void claimCreatesTagNamedOnlyOnTodo() {
        Dtos.GuestClaimRequest req = new Dtos.GuestClaimRequest(
                List.of(),
                List.of(new Dtos.GuestTodoRequest("Orphan tag task", null, null, null,
                        null, null, null, List.of("Urgent"), null, null)),
                List.of());

        Dtos.GuestClaimResponse r = service.claim(owner, req);

        assertEquals(1, r.importedTags());
        assertEquals(1, r.importedTodos());
    }

    @Test
    void emptyClaimImportsNothing() {
        Dtos.GuestClaimResponse r = service.claim(owner,
                new Dtos.GuestClaimRequest(null, null, null));
        assertEquals(0, r.importedTodos());
        assertEquals(0, r.importedNotes());
        assertEquals(0, r.importedTags());
    }

    @Test
    void claimSkipsBlankTitles() {
        Dtos.GuestClaimRequest req = new Dtos.GuestClaimRequest(
                List.of(),
                List.of(new Dtos.GuestTodoRequest("  ", null, null, null, null, null, null, null, null, null),
                        new Dtos.GuestTodoRequest("Real task", null, null, null, null, null, null, null, null, null)),
                List.of(new Dtos.GuestNoteRequest("", "x", false, null, null, null, null, 0)));

        Dtos.GuestClaimResponse r = service.claim(owner, req);

        assertEquals(1, r.importedTodos());
        assertEquals(0, r.importedNotes());
    }

    @Test
    void claimStoresEncryptedGuestNotesAsCiphertext() {
        owner.setNotesKeySalt("c2FsdA==");
        owner.setWrappedDekPassword("aXY=.Y3Q=");
        Dtos.GuestClaimRequest req = new Dtos.GuestClaimRequest(
                List.of(), List.of(),
                List.of(new Dtos.GuestNoteRequest(null, null, true,
                        "Y3Q=", "aXY=", "Y3Q=", "aXY=", 1)));

        Dtos.GuestClaimResponse r = service.claim(owner, req);

        assertEquals(1, r.importedNotes());
        ArgumentCaptor<Note> captor = ArgumentCaptor.forClass(Note.class);
        verify(noteRepository).save(captor.capture());
        assertTrue(captor.getValue().isEncrypted());
        assertEquals(null, captor.getValue().getTitle());
    }

    @Test
    void claimSkipsPlaintextNotesOnceKeysExist() {
        owner.setNotesKeySalt("c2FsdA==");
        owner.setWrappedDekPassword("aXY=.Y3Q=");
        Dtos.GuestClaimRequest req = new Dtos.GuestClaimRequest(
                List.of(), List.of(),
                List.of(new Dtos.GuestNoteRequest("Plain", "text", false, null, null, null, null, 0)));

        Dtos.GuestClaimResponse r = service.claim(owner, req);

        // The browser must encrypt before claiming; plaintext is refused.
        assertEquals(0, r.importedNotes());
    }

    @Test
    void oversizedClaimIsRejected() {
        List<Dtos.GuestTodoRequest> many = new ArrayList<>();
        for (int i = 0; i < GuestClaimServiceImpl.MAX_TODOS + 1; i++) {
            many.add(new Dtos.GuestTodoRequest("t" + i, null, null, null, null, null, null, null, null, null));
        }
        ApiException ex = assertThrows(ApiException.class,
                () -> service.claim(owner, new Dtos.GuestClaimRequest(List.of(), many, List.of())));
        assertEquals(400, ex.getStatus().value());
    }
}
