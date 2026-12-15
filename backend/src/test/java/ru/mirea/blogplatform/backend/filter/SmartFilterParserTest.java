package ru.mirea.blogplatform.backend.filter;

import org.junit.jupiter.api.Test;
import ru.mirea.blogplatform.backend.domain.Priority;
import ru.mirea.blogplatform.backend.domain.PostStatus;
import ru.mirea.blogplatform.backend.error.BadRequestException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Проверяет русские и английские команды умного фильтра. */
class SmartFilterParserTest {
    private final SmartFilterParser parser = new SmartFilterParser();

    @Test
    void parsesMixedSmartQuery() {
        PostFilter result = parser.parse("Java автор:author-1 оценка<3,5 избранное:да приоритет:высокий тег:java");
        assertThat(result.freeText()).isEqualTo("Java");
        assertThat(result.group()).isEqualTo("author-1");
        assertThat(result.status()).isNull();
        assertThat(result.debt()).isTrue();
        assertThat(result.risk()).isEqualTo(Priority.HIGH);
        assertThat(result.tag()).isEqualTo("java");
        assertThat(result.archived()).isFalse();
        assertThat(result.scores()).hasSize(1);
    }

    @Test
    void supportsQuotedFreeTextAndStatus() {
        PostFilter result = parser.parse("\"Иван Java\" status:review archived:all");
        assertThat(result.freeText()).isEqualTo("Иван Java");
        assertThat(result.status()).isEqualTo(PostStatus.REVIEW);
        assertThat(result.archived()).isNull();
    }

    @Test
    void rejectsOutOfRangeGrade() {
        assertThatThrownBy(() -> parser.parse("оценка>101"))
                .isInstanceOf(BadRequestException.class);
    }
}
