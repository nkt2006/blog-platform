package ru.mirea.blogplatform.backend.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import ru.mirea.blogplatform.backend.domain.Priority;
import ru.mirea.blogplatform.backend.domain.PostStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** DTO-контракты публикаций и массовых операций. */
public final class PostDtos {
    private PostDtos() {
    }

    /** Входная модель создания и изменения карточки. */
    public record PostRequest(
            @NotBlank @Size(max = 200) String externalId,
            @NotBlank @Size(max = 200) String title,
            @NotBlank @Size(max = 200) @Pattern(regexp = "[\\p{L}\\p{N}]+(?:-[\\p{L}\\p{N}]+)*") String slug,
            @NotBlank @Size(max = 20000) String content,
            @NotNull UUID authorId,
            @NotNull PostStatus status,
            @DecimalMin("0.00") @DecimalMax("100.00") BigDecimal editorialScore,
            boolean featured,
            @Size(max = 20) Set<@NotBlank @Size(max = 50) String> tags,
            Long version) {
    }

    /** Выходная публикация. */
    public record PostResponse(
            UUID id,
            String externalId,
            String title,
            String slug,
            String content,
            UUID authorId,
            String authorCode,
            PostStatus status,
            BigDecimal editorialScore,
            boolean featured,
            Priority priority,
            boolean archived,
            Instant archivedAt,
            Set<String> tags,
            Instant createdAt,
            Instant updatedAt,
            Instant publishedAt,
            long version) {
    }

    /** Поддерживаемые массовые действия. */
    public enum BulkAction { ARCHIVE, RESTORE, SET_STATUS, ADD_TAG, REMOVE_TAG }

    /** Запрос массового изменения. */
    public record BulkRequest(
            @NotNull @Size(min = 1, max = 500) Set<UUID> ids,
            @NotNull BulkAction action,
            PostStatus status,
            @Size(max = 50) String tag) {
    }

    /** Результат массовой операции с явным списком ошибок. */
    public record BulkResult(int requested, int succeeded, List<BulkFailure> failures) {
    }

    /** Ошибка отдельной записи в массовой операции. */
    public record BulkFailure(UUID id, String message) {
    }
}
