-- КР №1 остаётся источником: переносим записи, не удаляя исходные таблицы.
ALTER TABLE post ADD COLUMN published_at TIMESTAMPTZ;
ALTER TABLE post_comment ADD COLUMN moderation_status VARCHAR(20) NOT NULL DEFAULT 'PENDING'
    CHECK (moderation_status IN ('PENDING','APPROVED','REJECTED'));

INSERT INTO blog_author (id, code, name, active, created_at, updated_at)
SELECT gen_random_uuid(), 'author-' || id, name, true, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
FROM users;

INSERT INTO post (id, external_id, title, slug, content, author_id, status, priority,
                  archived, archived_at, created_at, updated_at, published_at)
SELECT gen_random_uuid(), 'KR1-' || p.id, p.title, p.slug, p.content, a.id, p.status,
       CASE WHEN p.status IN ('PUBLISHED','ARCHIVED') THEN 'NOT_APPLICABLE' ELSE 'MEDIUM' END,
       p.status = 'ARCHIVED',
       CASE WHEN p.status = 'ARCHIVED' THEN COALESCE(p.published_at, p.created_at) AT TIME ZONE 'Europe/Moscow' END,
       p.created_at AT TIME ZONE 'Europe/Moscow', p.created_at AT TIME ZONE 'Europe/Moscow',
       p.published_at AT TIME ZONE 'Europe/Moscow'
FROM blog_posts p
JOIN blog_author a ON a.code = 'author-' || p.author_id;

-- Исторические авторы комментариев не получают доступ к входу.
INSERT INTO app_user (id, email, display_name, password_hash, enabled, created_at, updated_at)
SELECT gen_random_uuid(), 'legacy-author-' || u.id || '@example.invalid', u.name, '!', false,
       CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
FROM users u WHERE EXISTS (SELECT 1 FROM comments c WHERE c.author_id = u.id);

INSERT INTO post_comment (id, post_id, author_id, body, pinned, created_at, updated_at, moderation_status)
SELECT gen_random_uuid(), p.id, a.id, c.text, false,
       c.created_at AT TIME ZONE 'Europe/Moscow', c.created_at AT TIME ZONE 'Europe/Moscow', c.status
FROM comments c
JOIN post p ON p.external_id = 'KR1-' || c.post_id
JOIN app_user a ON a.email = 'legacy-author-' || c.author_id || '@example.invalid';

CREATE UNIQUE INDEX uq_post_external_id_ci ON post (lower(external_id));
CREATE UNIQUE INDEX uq_post_slug_ci ON post (lower(slug));
CREATE UNIQUE INDEX uq_author_code_ci ON blog_author (lower(code));
