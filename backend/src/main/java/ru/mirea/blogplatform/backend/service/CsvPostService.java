package ru.mirea.blogplatform.backend.service;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVPrinter;
import org.apache.commons.csv.CSVRecord;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import ru.mirea.blogplatform.backend.config.AppProperties;
import ru.mirea.blogplatform.backend.domain.Post;
import ru.mirea.blogplatform.backend.domain.PostStatus;
import ru.mirea.blogplatform.backend.domain.Author;
import ru.mirea.blogplatform.backend.domain.UserAccount;
import ru.mirea.blogplatform.backend.dto.ImportDtos.ImportMode;
import ru.mirea.blogplatform.backend.dto.ImportDtos.ImportPreview;
import ru.mirea.blogplatform.backend.dto.ImportDtos.ImportResult;
import ru.mirea.blogplatform.backend.dto.ImportDtos.RowIssue;
import ru.mirea.blogplatform.backend.dto.PostDtos.PostRequest;
import ru.mirea.blogplatform.backend.dto.PostDtos.PostResponse;
import ru.mirea.blogplatform.backend.error.BadRequestException;
import ru.mirea.blogplatform.backend.filter.SmartFilterParser;
import ru.mirea.blogplatform.backend.filter.PostSpecifications;
import ru.mirea.blogplatform.backend.repository.PostRepository;
import ru.mirea.blogplatform.backend.repository.AuthorRepository;
import ru.mirea.blogplatform.backend.security.CurrentUserService;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Защищённый CSV import/export.
 *
 * <p>Предварительная проверка отделена от импорта: ошибки видны до записи в базу.
 * При экспорте нейтрализуются значения, которые Excel может воспринять как формулы.</p>
 */
@Service
public class CsvPostService {
    private static final String[] HEADERS = {
            "externalId", "slug", "title", "content", "author", "status", "editorialScore", "featured", "tags"
    };

    private final PostRepository posts;
    private final AuthorRepository authors;
    private final PostService postService;
    private final CurrentUserService currentUser;
    private final SmartFilterParser parser;
    private final PostMapper mapper;
    private final Validator validator;
    private final AppProperties properties;
    private final AuditService audit;
    private final TransactionTemplate rowTransaction;

    public CsvPostService(PostRepository posts, AuthorRepository authors,
                             PostService postService, CurrentUserService currentUser,
                             SmartFilterParser parser, PostMapper mapper, Validator validator,
                             AppProperties properties, AuditService audit, PlatformTransactionManager transactionManager) {
        this.posts = posts;
        this.authors = authors;
        this.postService = postService;
        this.currentUser = currentUser;
        this.parser = parser;
        this.mapper = mapper;
        this.validator = validator;
        this.properties = properties;
        this.audit = audit;
        this.rowTransaction = new TransactionTemplate(transactionManager);
    }

    /** Проверяет CSV без записи в базу. */
    @Transactional(readOnly = true)
    public ImportPreview preview(MultipartFile file, ImportMode mode) {
        ParsedFile parsed = parse(file, mode == null ? ImportMode.CREATE_ONLY : mode);
        return new ImportPreview(parsed.totalRows(), parsed.rows().size(), (parsed.totalRows() - parsed.rows().size()), parsed.issues());
    }

    /** Применяет только валидные строки и возвращает детальный итог. */
    public ImportResult apply(MultipartFile file, ImportMode mode) {
        ImportMode effectiveMode = mode == null ? ImportMode.CREATE_ONLY : mode;
        ParsedFile parsed = parse(file, effectiveMode);
        UserAccount actor = currentUser.requireEntity();
        int created = 0;
        int updated = 0;
        int skipped = (parsed.totalRows() - parsed.rows().size());
        List<RowIssue> runtimeIssues = new ArrayList<>(parsed.issues());

        for (ParsedRow row : parsed.rows()) {
            try {
                Boolean inserted = rowTransaction.execute(status -> {
                    Post existing = posts.findByExternalIdIgnoreCase(row.request().externalId()).orElse(null);
                    if (existing != null && effectiveMode == ImportMode.CREATE_ONLY) {
                        throw new BadRequestException("Запись уже существует");
                    }
                    postService.upsertFromImport(existing, row.request(), actor);
                    posts.flush();
                    return existing == null;
                });
                if (Boolean.TRUE.equals(inserted)) created++; else updated++;
            } catch (RuntimeException ex) {
                runtimeIssues.add(new RowIssue(row.rowNumber(), "row", safeMessage(ex)));
                skipped++;
            }
        }
        audit.record("POST_CSV_IMPORTED", "POST", null, "Импортирован CSV со публикациями",
                Map.of("created", created, "updated", updated, "skipped", skipped, "mode", effectiveMode.name()));
        return new ImportResult(parsed.totalRows(), created, updated, skipped, List.copyOf(runtimeIssues));
    }

    /** Потоково экспортирует текущую выборку без загрузки всего набора в память. */
    @Transactional(readOnly = true)
    public void export(String query, OutputStream output) throws IOException {
        // BOM записывается до создания CSVPrinter, иначе заголовок окажется перед BOM.
        output.write("\ufeff".getBytes(StandardCharsets.UTF_8));
        try (Writer writer = new OutputStreamWriter(output, StandardCharsets.UTF_8);
             CSVPrinter printer = new CSVPrinter(writer, CSVFormat.DEFAULT.builder().setHeader(HEADERS).get())) {
            int page = 0;
            while (true) {
                var result = posts.findAll(PostSpecifications.from(parser.parse(query)),
                        PageRequest.of(page, 500, Sort.by("slug").ascending().and(Sort.by("title").ascending())));
                for (Post post : result.getContent()) {
                    PostResponse dto = mapper.toResponse(post);
                    printer.printRecord(
                            safeCell(dto.externalId()), safeCell(dto.slug()), safeCell(dto.title()),
                            safeCell(dto.content()), safeCell(dto.authorCode()), dto.status(), dto.editorialScore(),
                            dto.featured(), safeCell(String.join("|", dto.tags())));
                }
                if (result.isLast()) break;
                page++;
            }
            printer.flush();
        }
        audit.record("POST_CSV_EXPORTED", "POST", null, "Экспортирована выборка публикаций", Map.of("query", query == null ? "" : query));
    }

    private ParsedFile parse(MultipartFile file, ImportMode mode) {
        if (file == null || file.isEmpty()) throw new BadRequestException("Выберите непустой CSV-файл");
        List<ParsedRow> validRows = new ArrayList<>();
        List<RowIssue> issues = new ArrayList<>();
        Set<String> externalIdsInFile = new LinkedHashSet<>();
        Set<String> slugsInFile = new LinkedHashSet<>();
        int total = 0;

        CSVFormat format = CSVFormat.DEFAULT.builder()
                .setHeader()
                .setSkipHeaderRecord(true)
                .setIgnoreEmptyLines(true)
                .setTrim(true)
                .get();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(file.getInputStream(), StandardCharsets.UTF_8));
             CSVParser csv = parseCsv(reader, format)) {
            validateHeaders(csv.getHeaderMap());

            for (CSVRecord record : csv) {
                total++;
                long rowNumber = record.getRecordNumber() + 1;
                if (total > properties.importLimits().maxRows()) {
                    throw new BadRequestException("CSV содержит больше " + properties.importLimits().maxRows() + " строк");
                }
                try {
                    ParsedRow row = toRow(record, rowNumber);
                    Set<ConstraintViolation<PostRequest>> violations = validator.validate(row.request());
                    if (!violations.isEmpty()) {
                        for (ConstraintViolation<PostRequest> violation : violations) {
                            issues.add(new RowIssue(rowNumber, violation.getPropertyPath().toString(), violation.getMessage()));
                        }
                        continue;
                    }
                    String key = row.request().externalId().toLowerCase(Locale.ROOT);
                    if (!externalIdsInFile.add(key)) {
                        issues.add(new RowIssue(rowNumber, "externalId", "Дубликат externalId внутри файла"));
                        continue;
                    }
                    if (mode == ImportMode.CREATE_ONLY && posts.existsByExternalIdIgnoreCase(row.request().externalId())) {
                        issues.add(new RowIssue(rowNumber, "externalId", "Запись уже существует"));
                        continue;
                    }
                    Post existing = posts.findByExternalIdIgnoreCase(row.request().externalId()).orElse(null);
                    if (existing != null) PostService.verifyTransition(existing.getStatus(), row.request().status());
                    String slug = row.request().slug().toLowerCase(Locale.ROOT);
                    boolean slugTaken = existing == null ? posts.existsBySlugIgnoreCase(slug)
                            : posts.existsBySlugIgnoreCaseAndIdNot(slug, existing.getId());
                    if (slugTaken || !slugsInFile.add(slug)) {
                        issues.add(new RowIssue(rowNumber, "slug", "Адрес уже занят или повторяется в CSV"));
                        continue;
                    }
                    validRows.add(row);
                } catch (RuntimeException ex) {
                    issues.add(new RowIssue(rowNumber, "row", safeMessage(ex)));
                }
            }
        } catch (IOException ex) {
            throw new BadRequestException("Не удалось прочитать CSV в UTF-8");
        } catch (IllegalArgumentException ex) {
            throw new BadRequestException("Некорректная структура CSV: " + ex.getMessage());
        }
        return new ParsedFile(total, List.copyOf(validRows), List.copyOf(issues));
    }

    private static CSVParser parseCsv(BufferedReader reader, CSVFormat format) throws IOException {
        reader.mark(1);
        if (reader.read() != 0xfeff) reader.reset();
        return CSVParser.parse(reader, format);
    }

    private ParsedRow toRow(CSVRecord record, long rowNumber) {
        String externalId = required(record, "externalId");
        String authorCode = required(record, "author");
        Author group = authorCode == null ? null : authors.findByCodeIgnoreCase(authorCode)
                .orElseThrow(() -> new BadRequestException("Автор не найдена: " + authorCode));
        if (group != null && !group.isActive()) throw new BadRequestException("Автор неактивна: " + authorCode);

        PostRequest request = new PostRequest(
                externalId,
                required(record, "title"),
                required(record, "slug"),
                required(record, "content"),
                group == null ? null : group.getId(),
                parseStatus(required(record, "status")),
                parseScore(nullable(record, "editorialScore")),
                parseBoolean(nullable(record, "featured")),
                parseTags(nullable(record, "tags")),
                null);
        return new ParsedRow(rowNumber, request);
    }

    private static void validateHeaders(Map<String, Integer> actual) {
        for (String header : HEADERS) {
            if (!actual.containsKey(header)) throw new BadRequestException("Отсутствует колонка: " + header);
        }
    }

    private static String required(CSVRecord record, String field) {
        String value = nullable(record, field);
        if (value == null) throw new BadRequestException("Не заполнено поле " + field);
        return value;
    }

    private static String nullable(CSVRecord record, String field) {
        String value = record.get(field);
        if (value == null) return null;
        value = value.replace("\ufeff", "").trim();
        return value.isEmpty() ? null : value;
    }


    private static BigDecimal parseScore(String value) {
        if (value == null) return null;
        try { return new BigDecimal(value.replace(',', '.')); }
        catch (NumberFormatException ex) { throw new BadRequestException("Некорректный editorialScore"); }
    }

    private static boolean parseBoolean(String value) {
        if (value == null) return false;
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "true", "1", "yes", "да" -> true;
            case "false", "0", "no", "нет" -> false;
            default -> throw new BadRequestException("featured принимает true/false или да/нет");
        };
    }

    private static PostStatus parseStatus(String value) {
        String normalized = value.toLowerCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        return switch (normalized) {
            case "draft", "черновик" -> PostStatus.DRAFT;
            case "review", "проверка", "на_проверке" -> PostStatus.REVIEW;
            case "archived", "архивный" -> PostStatus.ARCHIVED;
            case "published", "опубликована" -> PostStatus.PUBLISHED;
            default -> throw new BadRequestException("Неизвестный status: " + value);
        };
    }

    private static Set<String> parseTags(String value) {
        if (value == null) return Set.of();
        LinkedHashSet<String> tags = new LinkedHashSet<>();
        Arrays.stream(value.split("\\|")).map(String::trim).filter(v -> !v.isEmpty())
                .map(v -> v.toLowerCase(Locale.ROOT)).forEach(tags::add);
        return tags;
    }

    private static String safeCell(Object value) {
        if (value == null) return "";
        String cell = String.valueOf(value);
        if (!cell.isEmpty() && "=+-@\t\r".indexOf(cell.charAt(0)) >= 0) return "'" + cell;
        return cell;
    }

    private static String safeMessage(RuntimeException ex) {
        if (ex instanceof BadRequestException || ex instanceof ru.mirea.blogplatform.backend.error.ConflictException) {
            return ex.getMessage();
        }
        if (ex instanceof org.springframework.dao.DataIntegrityViolationException) {
            return "Нарушено ограничение базы данных. Проверьте уникальность и обязательные поля";
        }
        return "Не удалось обработать строку";
    }

    private record ParsedRow(long rowNumber, PostRequest request) { }
    private record ParsedFile(int totalRows, List<ParsedRow> rows, List<RowIssue> issues) { }
}
