package ru.mirea.blogplatform.backend.filter;

import org.springframework.stereotype.Component;
import ru.mirea.blogplatform.backend.domain.Priority;
import ru.mirea.blogplatform.backend.domain.PostStatus;
import ru.mirea.blogplatform.backend.error.BadRequestException;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Разбирает человекочитаемый фильтр в типобезопасную модель.
 *
 * <p>Исходная строка фильтра не объединяется с SQL/JPQL. Парсер принимает только
 * известные команды, а Criteria API передаёт значения через параметры.</p>
 */
@Component
public class SmartFilterParser {
    private static final Pattern TOKEN = Pattern.compile("\\\"([^\\\"]*)\\\"|(\\S+)");
    private static final Pattern SCORE = Pattern.compile("^(?:оценка|score)(<=|>=|=|<|>)([0-9]+(?:[.,][0-9]{1,2})?)$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** Разбирает строку; по умолчанию исключает архивные записи. */
    public PostFilter parse(String source) {
        List<String> free = new ArrayList<>();
        String group = null;
        PostStatus status = null;
        Boolean debt = null;
        Priority risk = null;
        String tag = null;
        Boolean archived = false;
        List<PostFilter.ScoreConstraint> scores = new ArrayList<>();

        if (source == null || source.isBlank()) {
            return new PostFilter("", null, null, null, null, null, false, List.of());
        }
        if (source.length() > 500) throw new BadRequestException("Строка фильтра слишком длинная");

        Matcher matcher = TOKEN.matcher(source.trim());
        while (matcher.find()) {
            String raw = matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
            String token = raw.trim();
            if (token.isEmpty()) continue;
            String lower = token.toLowerCase(Locale.ROOT);

            Matcher gradeMatcher = SCORE.matcher(lower);
            if (gradeMatcher.matches()) {
                BigDecimal value = new BigDecimal(gradeMatcher.group(2).replace(',', '.'));
                if (value.compareTo(BigDecimal.ZERO) < 0 || value.compareTo(new BigDecimal("100.00")) > 0) {
                    throw new BadRequestException("Значение оценки качества должно быть от 0 до 100");
                }
                scores.add(new PostFilter.ScoreConstraint(operator(gradeMatcher.group(1)), value));
                continue;
            }

            int colon = token.indexOf(':');
            if (colon > 0) {
                String key = lower.substring(0, colon);
                String value = stripQuotes(token.substring(colon + 1).trim());
                String normalized = value.toLowerCase(Locale.ROOT);
                switch (key) {
                    case "автор", "author" -> group = value;
                    case "статус", "status" -> status = status(normalized);
                    case "избранное", "featured" -> debt = booleanValue(normalized, "избранное");
                    case "приоритет", "priority" -> risk = risk(normalized);
                    case "тег", "tag" -> tag = value;
                    case "архив", "archived" -> archived = archivedValue(normalized);
                    default -> free.add(token);
                }
            } else {
                free.add(token);
            }
        }
        return new PostFilter(String.join(" ", free), blankToNull(group), status, debt, risk,
                blankToNull(tag), archived, List.copyOf(scores));
    }

    private static PostFilter.Operator operator(String value) {
        return switch (value) {
            case "<" -> PostFilter.Operator.LT;
            case "<=" -> PostFilter.Operator.LTE;
            case "=" -> PostFilter.Operator.EQ;
            case ">=" -> PostFilter.Operator.GTE;
            case ">" -> PostFilter.Operator.GT;
            default -> throw new BadRequestException("Неизвестный оператор оценки качества");
        };
    }

    private static PostStatus status(String value) {
        return switch (value.replace('-', '_')) {
            case "черновик", "draft" -> PostStatus.DRAFT;
            case "проверка", "на_проверке", "review" -> PostStatus.REVIEW;
            case "архивный", "archived" -> PostStatus.ARCHIVED;
            case "опубликована", "published" -> PostStatus.PUBLISHED;
            default -> throw new BadRequestException("Неизвестный статус: " + value);
        };
    }

    private static Priority risk(String value) {
        return switch (value) {
            case "не_применяется", "неприменимо", "not_applicable", "n/a" -> Priority.NOT_APPLICABLE;
            case "низкий", "low" -> Priority.LOW;
            case "средний", "medium" -> Priority.MEDIUM;
            case "высокий", "high" -> Priority.HIGH;
            case "критический", "critical" -> Priority.CRITICAL;
            default -> throw new BadRequestException("Неизвестный приоритет: " + value);
        };
    }

    private static Boolean booleanValue(String value, String field) {
        return switch (value) {
            case "да", "yes", "true", "1" -> true;
            case "нет", "no", "false", "0" -> false;
            default -> throw new BadRequestException("Поле «" + field + "» принимает да/нет");
        };
    }

    private static Boolean archivedValue(String value) {
        if (value.equals("все") || value.equals("all")) return null;
        return booleanValue(value, "архив");
    }

    private static String stripQuotes(String value) {
        return value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")
                ? value.substring(1, value.length() - 1) : value;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
