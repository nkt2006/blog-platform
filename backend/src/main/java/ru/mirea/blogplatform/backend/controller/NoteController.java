package ru.mirea.blogplatform.backend.controller;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ru.mirea.blogplatform.backend.dto.NoteDtos.NoteRequest;
import ru.mirea.blogplatform.backend.dto.NoteDtos.NoteResponse;
import ru.mirea.blogplatform.backend.service.NoteService;

import java.util.List;
import java.util.UUID;

/** REST-контур редакторских заметок. */
@RestController
@RequestMapping("/api/posts/{postId}/notes")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("hasAnyRole('VIEWER','EDITOR','ADMIN')")
public class NoteController {
    private final NoteService notes;

    public NoteController(NoteService notes) { this.notes = notes; }

    @GetMapping
    public List<NoteResponse> list(@PathVariable UUID postId) { return notes.list(postId); }

    @PostMapping
    @PreAuthorize("hasAnyRole('EDITOR','ADMIN')")
    public ResponseEntity<NoteResponse> create(@PathVariable UUID postId,
                                               @Valid @RequestBody NoteRequest request) {
        return ResponseEntity.status(201).body(notes.create(postId, request));
    }

    @PutMapping("/{noteId}")
    @PreAuthorize("hasAnyRole('EDITOR','ADMIN')")
    public NoteResponse update(@PathVariable UUID postId, @PathVariable UUID noteId,
                               @Valid @RequestBody NoteRequest request) {
        return notes.update(postId, noteId, request);
    }

    @DeleteMapping("/{noteId}")
    @PreAuthorize("hasAnyRole('EDITOR','ADMIN')")
    public ResponseEntity<Void> delete(@PathVariable UUID postId, @PathVariable UUID noteId) {
        notes.delete(postId, noteId);
        return ResponseEntity.noContent().build();
    }
}
