package ru.mirea.blogplatform.backend.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import ru.mirea.blogplatform.backend.domain.Author;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence gateway for study authors. */
public interface AuthorRepository extends JpaRepository<Author, UUID> {
    Optional<Author> findByCodeIgnoreCase(String code);
    boolean existsByCodeIgnoreCase(String code);
    List<Author> findAllByOrderByCodeAsc();
    List<Author> findByActiveTrueOrderByCodeAsc();
}
