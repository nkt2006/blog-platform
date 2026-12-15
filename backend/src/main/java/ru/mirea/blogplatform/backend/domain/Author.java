package ru.mirea.blogplatform.backend.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.util.UUID;

/** Автор, на которую ссылаются публикации. */
@Entity
@Table(name = "blog_author")
public class Author extends AuditedVersionedEntity {
    @Id
    private UUID id;

    @Column(nullable = false, unique = true, length = 50)
    private String code;

    @Column(length = 200)
    private String name;

    @Column(name = "active_since_year")
    private Integer activeSinceYear;

    @Column(nullable = false)
    private boolean active = true;

    protected Author() {
    }

    public Author(UUID id, String code, String name, Integer activeSinceYear) {
        this.id = id;
        this.code = code;
        this.name = name;
        this.activeSinceYear = activeSinceYear;
    }

    public UUID getId() { return id; }
    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public Integer getActiveSinceYear() { return activeSinceYear; }
    public void setActiveSinceYear(Integer activeSinceYear) { this.activeSinceYear = activeSinceYear; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
}
