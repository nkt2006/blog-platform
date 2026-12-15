CREATE TABLE app_user (
                          id UUID PRIMARY KEY,
                          email VARCHAR(254) NOT NULL UNIQUE,
                          display_name VARCHAR(160) NOT NULL,
                          password_hash VARCHAR(100) NOT NULL,
                          enabled BOOLEAN NOT NULL DEFAULT TRUE,
                          password_change_required BOOLEAN NOT NULL DEFAULT TRUE,
                          failed_login_attempts INTEGER NOT NULL DEFAULT 0,
                          locked_until TIMESTAMPTZ,
                          created_at TIMESTAMPTZ NOT NULL,
                          updated_at TIMESTAMPTZ NOT NULL,
                          version BIGINT NOT NULL DEFAULT 0
);

CREATE TABLE app_user_role (
                               user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
                               role VARCHAR(32) NOT NULL,
                               PRIMARY KEY (user_id, role)
);

CREATE TABLE refresh_session (
                                 id UUID PRIMARY KEY,
                                 user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
                                 token_hash VARCHAR(64) NOT NULL UNIQUE,
                                 expires_at TIMESTAMPTZ NOT NULL,
                                 revoked_at TIMESTAMPTZ,
                                 replaced_by UUID,
                                 user_agent VARCHAR(500),
                                 ip_address VARCHAR(64),
                                 created_at TIMESTAMPTZ NOT NULL,
                                 last_used_at TIMESTAMPTZ
);

CREATE INDEX idx_refresh_user
    ON refresh_session(user_id);

CREATE INDEX idx_refresh_expires
    ON refresh_session(expires_at);


CREATE TABLE blog_author (
                             id UUID PRIMARY KEY,
                             code VARCHAR(50) NOT NULL UNIQUE,
                             name VARCHAR(200),
                             active_since_year INTEGER,
                             active BOOLEAN NOT NULL DEFAULT TRUE,
                             created_at TIMESTAMPTZ NOT NULL,
                             updated_at TIMESTAMPTZ NOT NULL,
                             version BIGINT NOT NULL DEFAULT 0
);


CREATE TABLE post (
                         id UUID PRIMARY KEY,
                         external_id VARCHAR(200) NOT NULL UNIQUE,
                         title VARCHAR(200) NOT NULL,
                         slug VARCHAR(200) NOT NULL UNIQUE,
                         content TEXT NOT NULL,
                         author_id UUID NOT NULL REFERENCES blog_author(id),
                         status VARCHAR(32) NOT NULL CHECK (status IN ('DRAFT','REVIEW','PUBLISHED','ARCHIVED')),

    -- Оценка качества по 100-оценкаьной шкале.
                         editorial_score NUMERIC(5,2),

                         featured BOOLEAN NOT NULL DEFAULT FALSE,
                         priority VARCHAR(32) NOT NULL,
                         archived BOOLEAN NOT NULL DEFAULT FALSE,
                         archived_at TIMESTAMPTZ,
                         archived_by UUID REFERENCES app_user(id),
                         created_by UUID REFERENCES app_user(id),
                         updated_by UUID REFERENCES app_user(id),
                         created_at TIMESTAMPTZ NOT NULL,
                         updated_at TIMESTAMPTZ NOT NULL,
                         version BIGINT NOT NULL DEFAULT 0,

                         CONSTRAINT chk_post_editorial_score
                             CHECK (
                                 editorial_score IS NULL
                                     OR (editorial_score >= 0.00 AND editorial_score <= 100.00)
                                 )
);

COMMENT ON COLUMN post.editorial_score
    IS 'Оценка качества публикации по 100-оценкаьной шкале (0..100)';

CREATE INDEX idx_post_name
    ON post(lower(title));

CREATE INDEX idx_post_group
    ON post(author_id);

CREATE INDEX idx_post_status
    ON post(status);

CREATE INDEX idx_post_archived
    ON post(archived);

CREATE INDEX idx_post_risk
    ON post(priority);


CREATE TABLE post_tag (
                             post_id UUID NOT NULL REFERENCES post(id) ON DELETE CASCADE,
                             tag VARCHAR(50) NOT NULL,
                             PRIMARY KEY (post_id, tag)
);

CREATE INDEX idx_post_tag_value
    ON post_tag(tag);


CREATE TABLE post_comment (
                              id UUID PRIMARY KEY,
                              post_id UUID NOT NULL REFERENCES post(id) ON DELETE CASCADE,
                              author_id UUID NOT NULL REFERENCES app_user(id),
                              body VARCHAR(4000) NOT NULL,
                              pinned BOOLEAN NOT NULL DEFAULT FALSE,
                              created_at TIMESTAMPTZ NOT NULL,
                              updated_at TIMESTAMPTZ NOT NULL,
                              version BIGINT NOT NULL DEFAULT 0
);

CREATE INDEX idx_note_post
    ON post_comment(post_id, pinned DESC, created_at DESC);


CREATE TABLE audit_event (
                             id UUID PRIMARY KEY,
                             actor_id UUID,
                             actor_email VARCHAR(254),
                             event_type VARCHAR(80) NOT NULL,
                             entity_type VARCHAR(80),
                             entity_id UUID,
                             summary VARCHAR(1000) NOT NULL,
                             correlation_id VARCHAR(100),
                             ip_address VARCHAR(64),
                             user_agent VARCHAR(500),
                             occurred_at TIMESTAMPTZ NOT NULL,
                             details_json TEXT
);

CREATE INDEX idx_audit_occurred
    ON audit_event(occurred_at DESC);

CREATE INDEX idx_audit_actor
    ON audit_event(actor_email);

CREATE INDEX idx_audit_entity
    ON audit_event(entity_type, entity_id);
