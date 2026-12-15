package ru.mirea.blogplatform.backend.filter;

import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;
import ru.mirea.blogplatform.backend.domain.Post;
import ru.mirea.blogplatform.backend.domain.Author;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Создаёт параметризованную JPA Specification из разобранного фильтра. */
public final class PostSpecifications {
    private PostSpecifications() { }

    public static Specification<Post> from(PostFilter filter) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (filter.archived() != null) predicates.add(cb.equal(root.get("archived"), filter.archived()));
            if (filter.status() != null) predicates.add(cb.equal(root.get("status"), filter.status()));
            if (filter.debt() != null) predicates.add(cb.equal(root.get("featured"), filter.debt()));
            if (filter.risk() != null) predicates.add(cb.equal(root.get("priority"), filter.risk()));

            Join<Post, Author> authorJoin = root.join("author", JoinType.LEFT);
            if (filter.group() != null) {
                predicates.add(cb.like(cb.lower(authorJoin.get("code")), "%" + escape(filter.group()) + "%", '\\'));
            }
            if (filter.tag() != null) {
                Join<Post, String> tagJoin = root.joinSet("tags", JoinType.LEFT);
                predicates.add(cb.equal(cb.lower(tagJoin), filter.tag().toLowerCase(Locale.ROOT)));
            }
            if (filter.freeText() != null && !filter.freeText().isBlank()) {
                String like = "%" + escape(filter.freeText()) + "%";
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("slug")), like, '\\'),
                        cb.like(cb.lower(root.get("title")), like, '\\'),
                        cb.like(cb.lower(root.get("content")), like, '\\'),
                        cb.like(cb.lower(authorJoin.get("name")), like, '\\'),
                        cb.like(cb.lower(root.get("externalId")), like, '\\'),
                        cb.like(cb.lower(authorJoin.get("code")), like, '\\')));
            }
            filter.scores().forEach(constraint -> predicates.add(switch (constraint.operator()) {
                case LT -> cb.lessThan(root.get("editorialScore"), constraint.value());
                case LTE -> cb.lessThanOrEqualTo(root.get("editorialScore"), constraint.value());
                case EQ -> cb.equal(root.get("editorialScore"), constraint.value());
                case GTE -> cb.greaterThanOrEqualTo(root.get("editorialScore"), constraint.value());
                case GT -> cb.greaterThan(root.get("editorialScore"), constraint.value());
            }));
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    private static String escape(String value) {
        return value.toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
