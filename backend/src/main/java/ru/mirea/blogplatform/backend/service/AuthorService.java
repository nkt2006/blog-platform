package ru.mirea.blogplatform.backend.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.mirea.blogplatform.backend.domain.Author;
import ru.mirea.blogplatform.backend.dto.AuthorDtos.AuthorRequest;
import ru.mirea.blogplatform.backend.dto.AuthorDtos.AuthorResponse;
import ru.mirea.blogplatform.backend.error.BadRequestException;
import ru.mirea.blogplatform.backend.error.ConflictException;
import ru.mirea.blogplatform.backend.error.NotFoundException;
import ru.mirea.blogplatform.backend.repository.AuthorRepository;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Управляет справочником авторов публикаций. */
@Service
public class AuthorService {
    private final AuthorRepository authors;
    private final AuditService audit;

    public AuthorService(AuthorRepository authors, AuditService audit) {
        this.authors = authors;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public List<AuthorResponse> list(boolean activeOnly) {
        return (activeOnly ? authors.findByActiveTrueOrderByCodeAsc() : authors.findAllByOrderByCodeAsc())
                .stream().map(AuthorService::toResponse).toList();
    }

    @Transactional
    public AuthorResponse create(AuthorRequest request) {
        String code = normalizeCode(request.code());
        if (authors.existsByCodeIgnoreCase(code)) throw new ConflictException("Автор с таким кодом уже существует");
        Author group = new Author(UUID.randomUUID(), code, normalizeNullable(request.name()), request.activeSinceYear());
        if (request.active() != null) group.setActive(request.active());
        group = authors.saveAndFlush(group);
        audit.record("AUTHOR_CREATED", "AUTHOR", group.getId(), "Создан автор " + code, Map.of());
        return toResponse(group);
    }

    @Transactional
    public AuthorResponse update(UUID id, AuthorRequest request) {
        Author group = require(id);
        if (request.version() == null || request.version() != group.getVersion())
            throw new ConflictException("Данные автора уже изменились. Обновите список");
        String code = normalizeCode(request.code());
        authors.findByCodeIgnoreCase(code).filter(other -> !other.getId().equals(id)).ifPresent(other -> {
            throw new ConflictException("Автор с таким кодом уже существует");
        });
        group.setCode(code);
        group.setName(normalizeNullable(request.name()));
        group.setActiveSinceYear(request.activeSinceYear());
        if (request.active() != null) group.setActive(request.active());
        authors.flush();
        audit.record("AUTHOR_UPDATED", "AUTHOR", id, "Изменены данные автора " + code, Map.of());
        return toResponse(group);
    }

    @Transactional
    public AuthorResponse setActive(UUID id, boolean active, long version) {
        Author group = require(id);
        if (version != group.getVersion()) throw new ConflictException("Данные автора уже изменились. Обновите список");
        group.setActive(active);
        authors.flush();
        audit.record(active ? "AUTHOR_ACTIVATED" : "AUTHOR_DEACTIVATED", "AUTHOR", id,
                (active ? "Включён" : "Отключён") + " автор " + group.getCode(), Map.of());
        return toResponse(group);
    }

    private Author require(UUID id) {
        return authors.findById(id).orElseThrow(() -> new NotFoundException("Автор не найден"));
    }

    private static AuthorResponse toResponse(Author group) {
        return new AuthorResponse(group.getId(), group.getCode(), group.getName(), group.getActiveSinceYear(),
                group.isActive(), group.getCreatedAt(), group.getUpdatedAt(), group.getVersion());
    }

    private static String normalizeCode(String value) {
        if (value == null || value.isBlank()) throw new BadRequestException("Код автора обязателен");
        return value.trim().replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
    }

    private static String normalizeNullable(String value) {
        return value == null || value.isBlank() ? null : value.trim().replaceAll("\\s+", " ");
    }
}
