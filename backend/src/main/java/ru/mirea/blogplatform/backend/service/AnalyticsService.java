package ru.mirea.blogplatform.backend.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.mirea.blogplatform.backend.dto.AnalyticsDtos.AnalyticsResponse;
import ru.mirea.blogplatform.backend.dto.AnalyticsDtos.NamedCount;
import ru.mirea.blogplatform.backend.repository.PostRepository;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/** Формирует компактную аналитическую сводку на стороне базы. */
@Service
public class AnalyticsService {
    private final PostRepository posts;

    public AnalyticsService(PostRepository posts) {
        this.posts = posts;
    }

    @Transactional(readOnly = true)
    public AnalyticsResponse summary() {
        long total = posts.count();
        long active = posts.countByArchivedFalse();
        long archived = posts.countByArchivedTrue();
        long featuredCount = posts.countByArchivedFalseAndFeaturedTrue();
        BigDecimal average = posts.editorialScoreForActive();
        if (average != null) average = average.setScale(2, RoundingMode.HALF_UP);
        return new AnalyticsResponse(total, active, archived, featuredCount, average,
                map(posts.countActiveByAuthor()), map(posts.countActiveByStatus()), map(posts.countActiveByRisk()));
    }

    private static List<NamedCount> map(List<Object[]> rows) {
        return rows.stream().map(row -> new NamedCount(String.valueOf(row[0]), ((Number) row[1]).longValue())).toList();
    }
}
