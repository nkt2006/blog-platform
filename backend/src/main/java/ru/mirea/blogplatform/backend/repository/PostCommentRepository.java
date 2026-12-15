package ru.mirea.blogplatform.backend.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import ru.mirea.blogplatform.backend.domain.PostComment;

import java.util.List;
import java.util.UUID;

/** Persistence gateway for post notes. */
public interface PostCommentRepository extends JpaRepository<PostComment, UUID> {
    List<PostComment> findByPostIdOrderByPinnedDescCreatedAtDesc(UUID postId);
}
