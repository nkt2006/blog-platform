package ru.mirea.blogplatform.backend.dto;

import java.math.BigDecimal;
import java.util.List;

/** DTO аналитической панели. */
public final class AnalyticsDtos {
    private AnalyticsDtos() {
    }

    public record NamedCount(String name, long count) {
    }

    public record AnalyticsResponse(
            long total,
            long active,
            long archived,
            long featuredCount,
            BigDecimal editorialScore,
            List<NamedCount> byAuthor,
            List<NamedCount> byStatus,
            List<NamedCount> byRisk) {
    }
}
