package com.nova.todomanager.service;

import com.nova.todomanager.dto.Dtos;
import com.nova.todomanager.model.AppUser;
import com.nova.todomanager.repository.NoteRepository;
import com.nova.todomanager.repository.TodoRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Searches the owner's tasks (title, description, tag names) and
 * notes with one keyword. Still owner-scoped: another user's
 * data can never appear in the results.
 *
 * Encrypted notes cannot be searched on the server (it only holds
 * ciphertext) - the browser decrypts them and matches the keyword
 * locally, then merges those hits with this response. Only legacy
 * plaintext notes match here.
 */
@Service
public class SearchServiceImpl implements SearchService {

    private final TodoRepository todoRepository;
    private final NoteRepository noteRepository;

    public SearchServiceImpl(TodoRepository todoRepository, NoteRepository noteRepository) {
        this.todoRepository = todoRepository;
        this.noteRepository = noteRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public Dtos.SearchResponse search(AppUser owner, String query) {
        String keyword = query == null ? "" : query.trim().toLowerCase();
        if (keyword.isBlank()) {
            return new Dtos.SearchResponse("", List.of(), List.of());
        }
        List<Dtos.TodoResponse> todos = todoRepository.findByOwnerIdOrderByIdDesc(owner.getId())
                .stream()
                .filter(t -> contains(t.getTitle(), keyword)
                        || contains(t.getDescription(), keyword)
                        || contains(t.getCategory(), keyword)
                        || t.getTags().stream().anyMatch(tag -> contains(tag.getName(), keyword)))
                .map(Dtos.TodoResponse::from)
                .toList();
        // Encrypted notes have null plaintext, so they never match
        // here; the browser adds its locally-decrypted matches.
        List<Dtos.NoteResponse> notes = noteRepository.findByOwnerIdOrderByIdDesc(owner.getId())
                .stream()
                .filter(n -> !n.isEncrypted())
                .filter(n -> contains(n.getTitle(), keyword) || contains(n.getContent(), keyword))
                .map(Dtos.NoteResponse::from)
                .toList();
        return new Dtos.SearchResponse(query.trim(), todos, notes);
    }

    private boolean contains(String text, String keywordLower) {
        return text != null && text.toLowerCase().contains(keywordLower);
    }
}
