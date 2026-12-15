package ru.mirea.blogplatform.backend.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.UUID;

/** DTO-контракты авторов. */
public final class AuthorDtos {
    private AuthorDtos() {
    }

    public record AuthorRequest(
            @NotBlank @Size(max = 50) String code,
            @Size(max = 200) String name,
            @Min(2000) @Max(2100) Integer activeSinceYear,
            Boolean active,
            Long version) {
    }

    public record AuthorResponse(
            UUID id,
            String code,
            String name,
            Integer activeSinceYear,
            boolean active,
            Instant createdAt,
            Instant updatedAt,
            long version) {
    }
}
