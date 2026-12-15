package ru.mirea.blogplatform.backend.service;

import org.junit.jupiter.api.Test;
import ru.mirea.blogplatform.backend.domain.Priority;
import ru.mirea.blogplatform.backend.domain.PostStatus;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

/** Фиксирует бизнес-правила проверкаического приоритета. */
class PriorityCalculatorTest {
    private final PriorityCalculator calculator = new PriorityCalculator();

    @Test
    void debtAndLowGradeAreCritical() {
        assertThat(calculator.calculate(PostStatus.DRAFT, new BigDecimal("45.00"), true))
                .isEqualTo(Priority.CRITICAL);
    }

    @Test
    void goodGradeWithoutDebtIsLow() {
        assertThat(calculator.calculate(PostStatus.DRAFT, new BigDecimal("84.00"), false))
                .isEqualTo(Priority.LOW);
    }

    @Test
    void publishedPostDoesNotRequireReview() {
        assertThat(calculator.calculate(PostStatus.PUBLISHED, new BigDecimal("2.10"), true))
                .isEqualTo(Priority.NOT_APPLICABLE);
    }
}
