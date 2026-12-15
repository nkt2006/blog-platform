package ru.mirea.blogplatform.backend;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import ru.mirea.blogplatform.backend.domain.Author;
import ru.mirea.blogplatform.backend.domain.Role;
import ru.mirea.blogplatform.backend.domain.UserAccount;
import ru.mirea.blogplatform.backend.repository.AuthorRepository;
import ru.mirea.blogplatform.backend.repository.UserAccountRepository;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "app.permanent-delete-enabled=true")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RestWorkflowTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired UserAccountRepository users;
    @Autowired AuthorRepository authors;
    @Autowired PasswordEncoder encoder;

    @DynamicPropertySource
    static void optionalPostgres(DynamicPropertyRegistry registry) {
        String url = System.getenv("KR3_TEST_DB_URL");
        if (url == null || url.isBlank()) return;
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.datasource.username", () -> System.getenv("KR3_TEST_DB_USER"));
        registry.add("spring.datasource.password", () -> System.getenv("KR3_TEST_DB_PASSWORD"));
        registry.add("spring.flyway.enabled", () -> true);
        registry.add("spring.flyway.baseline-on-migrate",
                () -> Boolean.parseBoolean(System.getenv("KR3_TEST_DB_BASELINE")));
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
    }

    @Test
    void publishesWithVersionChecksAndArchives() throws Exception {
        String token = login(Role.ADMIN, false).path("accessToken").asText();
        Author author = authors.save(new Author(UUID.randomUUID(), "QA-AUTHOR", "Тестовый автор", null));
        Map<String, Object> input = new LinkedHashMap<>(Map.of(
                "externalId", "QA-001", "title", "Проверка REST", "slug", "qa-post",
                "content", "Текст тестовой публикации", "authorId", author.getId(), "status", "DRAFT",
                "editorialScore", 45, "featured", true, "tags", List.of("qa")));
        JsonNode created = body(mvc.perform(post("/api/posts").header("Authorization", bearer(token))
                .header("X-Correlation-ID", "kr3-workflow").contentType("application/json")
                .content(json.writeValueAsString(input))).andExpect(status().isCreated()));
        String path = "/api/posts/" + created.path("id").asText();
        input.put("version", created.path("version").asLong());
        input.put("status", "PUBLISHED");
        putPost(path, token, input).andExpect(status().isBadRequest());
        input.put("status", "REVIEW");
        JsonNode reviewed = body(putPost(path, token, input).andExpect(status().isOk()));
        assertThat(reviewed.path("version").asLong()).isGreaterThan(created.path("version").asLong());
        putPost(path, token, input).andExpect(status().isConflict());
        input.put("version", reviewed.path("version").asLong());
        input.put("status", "PUBLISHED");
        putPost(path, token, input).andExpect(status().isOk()).andExpect(jsonPath("$.publishedAt").exists());

        mvc.perform(get("/api/posts").param("q", "tag:qa featured:true score>=40")
                .param("sort", "created,desc").param("size", "1").header("Authorization", bearer(token)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1));
        JsonNode note = body(mvc.perform(post(path + "/notes").header("Authorization", bearer(token))
                .contentType("application/json").content("""
                        {"body":"Проверено", "pinned":true}
                        """)).andExpect(status().isCreated()));
        mvc.perform(put(path + "/notes/" + note.path("id").asText()).header("Authorization", bearer(token))
                .contentType("application/json").content("{\"body\":\"Уточнено\",\"pinned\":false,\"version\":"
                        + note.path("version").asLong() + "}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.body").value("Уточнено"));
        mvc.perform(post("/api/posts/bulk").header("Authorization", bearer(token)).contentType("application/json")
                .content(json.writeValueAsString(Map.of("ids", List.of(created.path("id").asText(), UUID.randomUUID()),
                        "action", "ADD_TAG", "tag", "bulk-test"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.succeeded").value(1))
                .andExpect(jsonPath("$.failures.length()").value(1));
        mvc.perform(delete(path).header("Authorization", bearer(token))).andExpect(status().isOk())
                .andExpect(jsonPath("$.archived").value(true));
        mvc.perform(post(path + "/restore").header("Authorization", bearer(token))).andExpect(status().isOk())
                .andExpect(jsonPath("$.archived").value(false));

        String csv = "\ufeffexternalId,slug,title,content,author,status,editorialScore,featured,tags\n"
                + "QA-CSV,qa-csv,CSV test,Content,QA-AUTHOR,DRAFT,80,false,csv-test\n";
        MockMultipartFile file = new MockMultipartFile("file", "test.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8));
        mvc.perform(multipart("/api/posts/import/preview").file(file).header("Authorization", bearer(token)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.validRows").value(1));
        mvc.perform(multipart("/api/posts/import/apply").file(file).header("Authorization", bearer(token)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.created").value(1));
        mvc.perform(multipart("/api/posts/import/apply").file(file).param("mode", "UPSERT_BY_EXTERNAL_ID")
                .header("Authorization", bearer(token))).andExpect(status().isOk()).andExpect(jsonPath("$.updated").value(1));
        String exported = mvc.perform(get("/api/posts/export").param("q", "tag:csv-test")
                .header("Authorization", bearer(token))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(exported).contains("QA-CSV").doesNotContain("QA-001");
        mvc.perform(get("/api/analytics/summary").header("Authorization", bearer(token))).andExpect(status().isOk());
        mvc.perform(get("/api/admin/audit").param("q", "kr3-workflow").header("Authorization", bearer(token)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(get("/v3/api-docs").header("Authorization", bearer(token))).andExpect(status().isOk());
    }

    @Test
    void checksRolesTemporaryPasswordAndRefreshRotation() throws Exception {
        mvc.perform(get("/api/posts")).andExpect(status().isUnauthorized());
        JsonNode viewer = login(Role.VIEWER, true);
        String token = viewer.path("accessToken").asText();
        mvc.perform(get("/api/posts").header("Authorization", bearer(token))).andExpect(status().isForbidden());
        mvc.perform(post("/api/auth/change-initial-password").header("Authorization", bearer(token))
                .contentType("application/json").content("{\"newPassword\":\"Permanent9!Passphrase\"}"))
                .andExpect(status().isNoContent());
        String refresh = viewer.path("refreshToken").asText();
        JsonNode rotated = body(refresh(refresh).andExpect(status().isOk()));
        String nextToken = rotated.path("accessToken").asText();
        mvc.perform(get("/api/posts").header("Authorization", bearer(nextToken))).andExpect(status().isOk());
        mvc.perform(get("/api/admin/users").header("Authorization", bearer(nextToken))).andExpect(status().isForbidden());
        refresh(refresh).andExpect(status().isUnauthorized());
        refresh(rotated.path("refreshToken").asText()).andExpect(status().isUnauthorized());
    }

    private JsonNode login(Role role, boolean temporary) throws Exception {
        String email = UUID.randomUUID() + "@example.test";
        String password = "Temporary7!Passphrase";
        UserAccount account = new UserAccount(UUID.randomUUID(), email, "Test", encoder.encode(password), Set.of(role));
        account.setPasswordChangeRequired(temporary);
        users.saveAndFlush(account);
        return body(mvc.perform(post("/api/auth/login").contentType("application/json")
                .content(json.writeValueAsString(Map.of("email", email, "password", password))))
                .andExpect(status().isOk()));
    }

    private ResultActions putPost(String path, String token, Map<String, Object> input) throws Exception {
        return mvc.perform(put(path).header("Authorization", bearer(token)).contentType("application/json")
                .content(json.writeValueAsString(input)));
    }

    private ResultActions refresh(String token) throws Exception {
        return mvc.perform(post("/api/auth/refresh").contentType("application/json")
                .content(json.writeValueAsString(Map.of("refreshToken", token))));
    }

    private JsonNode body(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsByteArray());
    }

    private static String bearer(String token) { return "Bearer " + token; }
}
