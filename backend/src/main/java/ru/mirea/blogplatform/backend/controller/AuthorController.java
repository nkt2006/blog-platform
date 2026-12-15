package ru.mirea.blogplatform.backend.controller;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.mirea.blogplatform.backend.dto.AuthorDtos.AuthorRequest;
import ru.mirea.blogplatform.backend.dto.AuthorDtos.AuthorResponse;
import ru.mirea.blogplatform.backend.service.AuthorService;

import java.util.List;
import java.util.UUID;

/** REST-контур авторов. */
@RestController
@RequestMapping("/api/authors")
@SecurityRequirement(name = "bearerAuth")
public class AuthorController {
    private final AuthorService authors;

    public AuthorController(AuthorService authors) { this.authors = authors; }

    @GetMapping
    @PreAuthorize("hasAnyRole('VIEWER','EDITOR','ADMIN')")
    public List<AuthorResponse> list(@RequestParam(defaultValue = "false") boolean activeOnly) {
        return authors.list(activeOnly);
    }

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<AuthorResponse> create(@Valid @RequestBody AuthorRequest request) {
        return ResponseEntity.status(201).body(authors.create(request));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public AuthorResponse update(@PathVariable UUID id, @Valid @RequestBody AuthorRequest request) {
        return authors.update(id, request);
    }

    @PatchMapping("/{id}/active")
    @PreAuthorize("hasRole('ADMIN')")
    public AuthorResponse setActive(@PathVariable UUID id, @RequestParam boolean active, @RequestParam long version) {
        return authors.setActive(id, active, version);
    }
}
