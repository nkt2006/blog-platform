package ru.mirea.blogplatform.backend.service;

import org.springframework.stereotype.Component;
import ru.mirea.blogplatform.backend.domain.Priority;
import ru.mirea.blogplatform.backend.domain.PostStatus;

import java.math.BigDecimal;

/** Рассчитывает приоритет редакторской проверки. */
@Component
public class PriorityCalculator {
    public Priority calculate(PostStatus status, BigDecimal average, boolean featured) {
        if (status == PostStatus.ARCHIVED || status == PostStatus.PUBLISHED) return Priority.NOT_APPLICABLE;
        if (featured && (average == null || average.compareTo(new BigDecimal("60.00")) < 0)) return Priority.CRITICAL;
        if (featured || (average != null && average.compareTo(new BigDecimal("60.00")) < 0)) return Priority.HIGH;
        if (average == null || average.compareTo(new BigDecimal("75.00")) < 0) return Priority.MEDIUM;
        return Priority.LOW;
    }
}
