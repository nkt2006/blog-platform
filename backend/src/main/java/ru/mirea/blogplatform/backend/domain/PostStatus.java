package ru.mirea.blogplatform.backend.domain;

/** Этап редакционного процесса публикации. */
public enum PostStatus {
    DRAFT,
    REVIEW,
    ARCHIVED,
    PUBLISHED
}
