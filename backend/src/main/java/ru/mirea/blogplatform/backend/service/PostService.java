package ru.mirea.blogplatform.backend.service;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.mirea.blogplatform.backend.config.AppProperties;
import ru.mirea.blogplatform.backend.domain.Post;
import ru.mirea.blogplatform.backend.domain.PostStatus;
import ru.mirea.blogplatform.backend.domain.Author;
import ru.mirea.blogplatform.backend.domain.UserAccount;
import ru.mirea.blogplatform.backend.dto.PostDtos.BulkAction;
import ru.mirea.blogplatform.backend.dto.PostDtos.BulkFailure;
import ru.mirea.blogplatform.backend.dto.PostDtos.BulkRequest;
import ru.mirea.blogplatform.backend.dto.PostDtos.BulkResult;
import ru.mirea.blogplatform.backend.dto.PostDtos.PostRequest;
import ru.mirea.blogplatform.backend.dto.PostDtos.PostResponse;
import ru.mirea.blogplatform.backend.error.BadRequestException;
import ru.mirea.blogplatform.backend.error.ConflictException;
import ru.mirea.blogplatform.backend.error.NotFoundException;
import ru.mirea.blogplatform.backend.filter.SmartFilterParser;
import ru.mirea.blogplatform.backend.filter.PostFilter;
import ru.mirea.blogplatform.backend.filter.PostSpecifications;
import ru.mirea.blogplatform.backend.repository.PostCommentRepository;
import ru.mirea.blogplatform.backend.repository.PostRepository;
import ru.mirea.blogplatform.backend.repository.AuthorRepository;
import ru.mirea.blogplatform.backend.security.CurrentUserService;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Основной прикладной сервис публикаций. */
@Service
public class PostService {
    private final PostRepository posts;
    private final AuthorRepository authors;
    private final CurrentUserService currentUser;
    private final SmartFilterParser parser;
    private final PostMapper mapper;
    private final PriorityCalculator riskCalculator;
    private final AuditService audit;
    private final AppProperties properties;

    public PostService(PostRepository posts,
                          AuthorRepository authors, CurrentUserService currentUser,
                          SmartFilterParser parser, PostMapper mapper,
                          PriorityCalculator riskCalculator, AuditService audit,
                          AppProperties properties) {
        this.posts = posts;
        this.authors = authors;
        this.currentUser = currentUser;
        this.parser = parser;
        this.mapper = mapper;
        this.riskCalculator = riskCalculator;
        this.audit = audit;
        this.properties = properties;
    }

    /** Выполняет безопасный умный поиск с пагинацией. */
    @Transactional(readOnly = true)
    public Page<PostResponse> search(String query, Pageable pageable) {
        PostFilter filter = parser.parse(query);
        return posts.findAll(PostSpecifications.from(filter), pageable).map(mapper::toResponse);
    }

    /** Возвращает одну карточку независимо от архивного статуса. */
    @Transactional(readOnly = true)
    public PostResponse get(UUID id) {
        return mapper.toResponse(require(id));
    }

    /** Создаёт карточку и рассчитывает приоритет на сервере. */
    @Transactional
    public PostResponse create(PostRequest request) {
        if (request.status() != PostStatus.DRAFT) throw new BadRequestException("Новая публикация должна быть черновиком");
        UserAccount actor = currentUser.requireEntity();
        validateExternalId(request.externalId(), null);
        Post post = new Post(UUID.randomUUID(), normalizeRequired(request.title()),
                normalizeRequired(request.slug()), actor);
        apply(post, request, actor);
        post = posts.saveAndFlush(post);
        audit.record("POST_CREATED", "POST", post.getId(),
                "Создана публикация " + displayName(post), Map.of());
        return mapper.toResponse(post);
    }

    /** Изменяет карточку только при совпадении optimistic version. */
    @Transactional
    public PostResponse update(UUID id, PostRequest request) {
        Post post = require(id);
        verifyVersion(request.version(), post.getVersion());
        verifyTransition(post.getStatus(), request.status());
        validateExternalId(request.externalId(), id);
        UserAccount actor = currentUser.requireEntity();
        apply(post, request, actor);
        posts.flush();
        audit.record("POST_UPDATED", "POST", id,
                "Изменена публикация " + displayName(post), Map.of("version", post.getVersion()));
        return mapper.toResponse(post);
    }

    /** Архивирует карточку вместо физического удаления. */
    @Transactional
    public PostResponse archive(UUID id) {
        Post post = require(id);
        archiveInternal(post, currentUser.requireEntity());
        posts.flush();
        audit.record("POST_ARCHIVED", "POST", id,
                "Публикация перемещена в архив", Map.of());
        return mapper.toResponse(post);
    }

    /** Возвращает карточку из архива. */
    @Transactional
    public PostResponse restore(UUID id) {
        Post post = require(id);
        post.setArchived(false);
        post.setArchivedAt(null);
        post.setArchivedBy(null);
        post.setUpdatedBy(currentUser.requireEntity());
        posts.flush();
        audit.record("POST_RESTORED", "POST", id,
                "Публикация восстановлена из архива", Map.of());
        return mapper.toResponse(post);
    }

    /**
     * Безвозвратно удаляет запись только при включённом feature flag и явном подтверждении.
     */
    @Transactional
    public void permanentDelete(UUID id, String confirmation) {
        if (!properties.permanentDeleteEnabled()) {
            throw new BadRequestException("Безвозвратное удаление отключено конфигурацией сервера");
        }
        if (!"PERMANENTLY_DELETE".equals(confirmation)) {
            throw new BadRequestException("Для удаления требуется заголовок X-Confirm-Delete: PERMANENTLY_DELETE");
        }
        Post post = require(id);
        if (!post.isArchived()) throw new ConflictException("Сначала переместите публикацию в архив");
        String name = displayName(post);
        posts.delete(post);
        audit.record("POST_PERMANENTLY_DELETED", "POST", id,
                "Безвозвратно удалена карточка " + name, Map.of());
    }

    /** Выполняет ограниченную массовую операцию и сообщает ошибки отдельных UUID. */
    @Transactional
    public BulkResult bulk(BulkRequest request) {
        validateBulkRequest(request);
        UserAccount actor = currentUser.requireEntity();
        int succeeded = 0;
        var failures = new ArrayList<BulkFailure>();
        for (UUID id : request.ids()) {
            Post post = posts.findById(id).orElse(null);
            if (post == null) {
                failures.add(new BulkFailure(id, "Публикация не найдена"));
                continue;
            }
            try {
                applyBulk(post, request, actor);
                succeeded++;
            } catch (RuntimeException ex) {
                failures.add(new BulkFailure(id, ex.getMessage()));
            }
        }
        audit.record("POST_BULK_" + request.action().name(), "POST", null,
                "Выполнена массовая операция", Map.of("requested", request.ids().size(), "succeeded", succeeded));
        return new BulkResult(request.ids().size(), succeeded, failures);
    }

    /** Используется CSV-сервисом внутри транзакции без дублирования правил. */
    Post upsertFromImport(Post existing, PostRequest request, UserAccount actor) {
        if (existing == null) {
            Post created = new Post(UUID.randomUUID(), normalizeRequired(request.title()),
                    normalizeRequired(request.slug()), actor);
            apply(created, request, actor);
            return posts.save(created);
        }
        verifyTransition(existing.getStatus(), request.status());
        apply(existing, request, actor);
        return existing;
    }

    private void apply(Post post, PostRequest request, UserAccount actor) {
        String slug = normalizeRequired(request.slug()).toLowerCase(Locale.ROOT);
        if (posts.existsBySlugIgnoreCaseAndIdNot(slug, post.getId())) {
            throw new ConflictException("Этот адрес публикации уже занят");
        }
        Author author = resolveAuthor(request.authorId());
        Set<String> tags = normalizeTags(request.tags());
        post.setExternalId(normalizeNullable(request.externalId()));
        post.setTitle(normalizeRequired(request.title()));
        post.setSlug(slug);
        post.setContent(request.content().strip());
        post.setAuthor(author);
        setStatus(post, request.status());
        post.setEditorialScore(request.editorialScore());
        post.setFeatured(request.featured());
        post.setTags(tags);
        post.setPriority(riskCalculator.calculate(request.status(), request.editorialScore(), request.featured()));
        post.setUpdatedBy(actor);
    }

    private void applyBulk(Post post, BulkRequest request, UserAccount actor) {
        switch (request.action()) {
            case ARCHIVE -> archiveInternal(post, actor);
            case RESTORE -> {
                post.setArchived(false);
                post.setArchivedAt(null);
                post.setArchivedBy(null);
                post.setUpdatedBy(actor);
            }
            case SET_STATUS -> {
                verifyTransition(post.getStatus(), request.status());
                setStatus(post, request.status());
                post.setPriority(riskCalculator.calculate(post.getStatus(), post.getEditorialScore(), post.isFeatured()));
                post.setUpdatedBy(actor);
            }
            case ADD_TAG -> {
                Set<String> tags = new LinkedHashSet<>(post.getTags());
                tags.add(normalizeTag(request.tag()));
                post.setTags(tags);
                post.setUpdatedBy(actor);
            }
            case REMOVE_TAG -> {
                Set<String> tags = new LinkedHashSet<>(post.getTags());
                tags.remove(normalizeTag(request.tag()));
                post.setTags(tags);
                post.setUpdatedBy(actor);
            }
        }
    }

    private static void validateBulkRequest(BulkRequest request) {
        if (request.action() == BulkAction.SET_STATUS && request.status() == null) {
            throw new BadRequestException("Для SET_STATUS требуется status");
        }
        if ((request.action() == BulkAction.ADD_TAG || request.action() == BulkAction.REMOVE_TAG)
                && (request.tag() == null || request.tag().isBlank())) {
            throw new BadRequestException("Для операции с тегом требуется tag");
        }
    }

    private static void archiveInternal(Post post, UserAccount actor) {
        post.setArchived(true);
        post.setArchivedAt(Instant.now());
        post.setArchivedBy(actor);
        post.setUpdatedBy(actor);
    }

    private Post require(UUID id) {
        return posts.findById(id).orElseThrow(() -> new NotFoundException("Публикация не найдена"));
    }

    private Author resolveAuthor(UUID id) {
        if (id == null) throw new BadRequestException("Выберите автора");
        Author group = authors.findById(id).orElseThrow(() -> new BadRequestException("Автор не найден"));
        if (!group.isActive()) throw new BadRequestException("Нельзя назначить неактивного автора");
        return group;
    }

    private void validateExternalId(String externalId, UUID currentId) {
        String normalized = normalizeNullable(externalId);
        if (normalized == null) return;
        boolean exists = currentId == null
                ? posts.existsByExternalIdIgnoreCase(normalized)
                : posts.existsByExternalIdIgnoreCaseAndIdNot(normalized, currentId);
        if (exists) throw new ConflictException("Внешний идентификатор уже используется");
    }

    private static void verifyVersion(Long requested, long actual) {
        if (requested == null) throw new BadRequestException("Для изменения требуется поле version");
        if (requested != actual) throw new ConflictException("Карточка уже изменена. Обновите данные и повторите операцию");
    }

    private static Set<String> normalizeTags(Set<String> tags) {
        if (tags == null) return Set.of();
        LinkedHashSet<String> result = new LinkedHashSet<>();
        for (String tag : tags) result.add(normalizeTag(tag));
        if (result.size() > 20) throw new BadRequestException("Допустимо не более 20 тегов");
        return result;
    }

    private static String normalizeTag(String value) {
        String normalized = normalizeRequired(value).toLowerCase(Locale.ROOT);
        if (normalized.length() > 50) throw new BadRequestException("Тег длиннее 50 символов");
        return normalized;
    }

    static void verifyTransition(PostStatus current, PostStatus next) {
        if (current == next) return;
        boolean allowed = switch (current) {
            case DRAFT -> next == PostStatus.REVIEW;
            case REVIEW -> next == PostStatus.PUBLISHED;
            case PUBLISHED -> next == PostStatus.ARCHIVED;
            case ARCHIVED -> false;
        };
        if (!allowed) throw new BadRequestException("Недопустимый переход статуса: " + current + " → " + next);
    }

    private static void setStatus(Post post, PostStatus status) {
        if (status == PostStatus.PUBLISHED && post.getPublishedAt() == null) {
            post.setPublishedAt(Instant.now());
        }
        post.setStatus(status);
    }

    private static String normalizeRequired(String value) {
        if (value == null || value.trim().isEmpty()) throw new BadRequestException("Обязательное текстовое поле не заполнено");
        return value.trim().replaceAll("\\s+", " ");
    }

    private static String normalizeNullable(String value) {
        return value == null || value.trim().isEmpty() ? null : value.trim().replaceAll("\\s+", " ");
    }

    private static String displayName(Post post) {
        return post.getTitle();
    }
}
