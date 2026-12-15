package ru.mirea.blogplatform.backend.filter;

import ru.mirea.blogplatform.backend.domain.Priority;
import ru.mirea.blogplatform.backend.domain.PostStatus;

import java.math.BigDecimal;
import java.util.List;

/** Результат безопасного разбора строки умного фильтра. */
public record PostFilter(
        String freeText,
        String group,
        PostStatus status,
        Boolean debt,
        Priority risk,
        String tag,
        Boolean archived,
        List<ScoreConstraint> scores) {

    public enum Operator { LT, LTE, EQ, GTE, GT }
    public record ScoreConstraint(Operator operator, BigDecimal value) { }
}
