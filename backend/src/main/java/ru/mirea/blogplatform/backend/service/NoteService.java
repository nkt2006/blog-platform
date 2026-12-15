package ru.mirea.blogplatform.backend.service;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.mirea.blogplatform.backend.domain.Role;
import ru.mirea.blogplatform.backend.domain.Post;
import ru.mirea.blogplatform.backend.domain.PostComment;
import ru.mirea.blogplatform.backend.domain.UserAccount;
import ru.mirea.blogplatform.backend.dto.NoteDtos.NoteRequest;
import ru.mirea.blogplatform.backend.dto.NoteDtos.NoteResponse;
import ru.mirea.blogplatform.backend.error.ConflictException;
import ru.mirea.blogplatform.backend.error.NotFoundException;
import ru.mirea.blogplatform.backend.repository.PostCommentRepository;
import ru.mirea.blogplatform.backend.repository.PostRepository;
import ru.mirea.blogplatform.backend.security.CurrentUserService;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Управляет заметками и авторскими правами на их изменение. */
@Service
public class NoteService {
    private final PostCommentRepository notes;
    private final PostRepository posts;
    private final CurrentUserService currentUser;
    private final AuditService audit;

    public NoteService(PostCommentRepository notes, PostRepository posts,
                       CurrentUserService currentUser, AuditService audit) {
        this.notes = notes;
        this.posts = posts;
        this.currentUser = currentUser;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public List<NoteResponse> list(UUID postId) {
        requirePost(postId);
        return notes.findByPostIdOrderByPinnedDescCreatedAtDesc(postId).stream().map(NoteService::toResponse).toList();
    }

    @Transactional
    public NoteResponse create(UUID postId, NoteRequest request) {
        Post post = requirePost(postId);
        UserAccount actor = currentUser.requireEntity();
        PostComment note = new PostComment(UUID.randomUUID(), post, actor, request.body().trim(), request.pinned());
        note = notes.saveAndFlush(note);
        audit.record("NOTE_CREATED", "POST_COMMENT", note.getId(), "Добавлен комментарий к публикации", Map.of("postId", postId));
        return toResponse(note);
    }

    @Transactional
    public NoteResponse update(UUID postId, UUID noteId, NoteRequest request) {
        PostComment note = requireNote(postId, noteId);
        UserAccount actor = currentUser.requireEntity();
        assertOwnerOrAdmin(note, actor);
        if (request.version() == null || request.version() != note.getVersion())
            throw new ConflictException("Заметка уже изменена. Обновите данные");
        note.setBody(request.body().trim());
        note.setPinned(request.pinned());
        notes.flush();
        audit.record("NOTE_UPDATED", "POST_NOTE", noteId, "Изменена заметка", Map.of("postId", postId));
        return toResponse(note);
    }

    @Transactional
    public void delete(UUID postId, UUID noteId) {
        PostComment note = requireNote(postId, noteId);
        UserAccount actor = currentUser.requireEntity();
        assertOwnerOrAdmin(note, actor);
        notes.delete(note);
        audit.record("NOTE_DELETED", "POST_NOTE", noteId, "Удалена заметка", Map.of("postId", postId));
    }

    private Post requirePost(UUID id) {
        return posts.findById(id).orElseThrow(() -> new NotFoundException("Публикация не найдена"));
    }

    private PostComment requireNote(UUID postId, UUID noteId) {
        PostComment note = notes.findById(noteId).orElseThrow(() -> new NotFoundException("Заметка не найдена"));
        if (!note.getPost().getId().equals(postId)) throw new NotFoundException("Заметка не найдена");
        return note;
    }

    private static void assertOwnerOrAdmin(PostComment note, UserAccount actor) {
        if (!note.getAuthor().getId().equals(actor.getId()) && !actor.getRoles().contains(Role.ADMIN)) {
            throw new AccessDeniedException("Only note author or administrator can modify it");
        }
    }

    private static NoteResponse toResponse(PostComment note) {
        return new NoteResponse(note.getId(), note.getPost().getId(), note.getAuthor().getId(),
                note.getAuthor().getDisplayName(), note.getBody(), note.isPinned(),
                note.getCreatedAt(), note.getUpdatedAt(), note.getVersion());
    }
}
