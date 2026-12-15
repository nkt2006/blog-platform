package ru.mirea.blogplatform.backend.domain;

/** Рассчитанный уровень проверкаического приоритета. */
public enum Priority {
    /** Опубликованные и архивные записи не требуют редакторской проверки. */
    NOT_APPLICABLE,
    LOW,
    MEDIUM,
    HIGH,
    CRITICAL
}
