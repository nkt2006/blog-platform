package ru.mirea.blogplatform.backend.service;

import org.springframework.stereotype.Component;
import ru.mirea.blogplatform.backend.domain.Post;
import ru.mirea.blogplatform.backend.dto.PostDtos.PostResponse;

import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Преобразует entity в публичный DTO внутри активной транзакции. */
@Component
public class PostMapper {
    public PostResponse toResponse(Post post) {
        return new PostResponse(post.getId(), post.getExternalId(), post.getTitle(),
                post.getSlug(), post.getContent(),
                post.getAuthor() == null ? null : post.getAuthor().getId(),
                post.getAuthor() == null ? null : post.getAuthor().getCode(),
                post.getStatus(), post.getEditorialScore(), post.isFeatured(), post.getPriority(),
                post.isArchived(), post.getArchivedAt(), Set.copyOf(post.getTags()),
                post.getCreatedAt(), post.getUpdatedAt(), post.getPublishedAt(), post.getVersion());
    }
}
