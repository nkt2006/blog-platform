package ru.mirea.blogplatform.backend.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import ru.mirea.blogplatform.backend.domain.Post;
import ru.mirea.blogplatform.backend.domain.PostStatus;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence gateway for posts, smart specifications and compact analytics. */
public interface PostRepository extends JpaRepository<Post, UUID>, JpaSpecificationExecutor<Post> {
    boolean existsByExternalIdIgnoreCase(String externalId);
    boolean existsByExternalIdIgnoreCaseAndIdNot(String externalId, UUID id);
    Optional<Post> findByExternalIdIgnoreCase(String externalId);
    boolean existsBySlugIgnoreCase(String slug);
    boolean existsBySlugIgnoreCaseAndIdNot(String slug, UUID id);
    long countByArchivedFalse();
    long countByArchivedTrue();
    long countByArchivedFalseAndFeaturedTrue();
    long countByArchivedFalseAndStatus(PostStatus status);

    @Query("select coalesce(avg(s.editorialScore), 0) from Post s where s.archived = false and s.editorialScore is not null")
    BigDecimal editorialScoreForActive();

    @Query("select a.name, count(s) from Post s join s.author a " +
           "where s.archived = false group by a.id, a.name order by count(s) desc")
    List<Object[]> countActiveByAuthor();

    @Query("select s.status, count(s) from Post s where s.archived = false group by s.status order by count(s) desc")
    List<Object[]> countActiveByStatus();

    @Query("select s.priority, count(s) from Post s where s.archived = false group by s.priority order by count(s) desc")
    List<Object[]> countActiveByRisk();
}
