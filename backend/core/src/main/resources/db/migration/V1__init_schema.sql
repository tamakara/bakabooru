-- Extensions
CREATE EXTENSION IF NOT EXISTS vector;
CREATE EXTENSION IF NOT EXISTS pg_trgm;

-- Primary asset table
CREATE TABLE images
(
    id             BIGSERIAL PRIMARY KEY,
    title          TEXT        NOT NULL,
    file_name      TEXT        NOT NULL,
    extension      TEXT        NOT NULL,
    size           BIGINT      NOT NULL,
    width          INTEGER     NOT NULL,
    height         INTEGER     NOT NULL,
    hash           TEXT        NOT NULL UNIQUE,
    status         TEXT        NOT NULL DEFAULT 'NORMAL',
    view_count     BIGINT      NOT NULL DEFAULT 0,
    analysis_error TEXT,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_images_status CHECK (status IN ('NORMAL', 'ANALYZING', 'ERROR'))
);

CREATE INDEX idx_images_status ON images (status);
CREATE INDEX idx_images_created_at ON images (created_at DESC, id DESC);
CREATE INDEX idx_images_title_trgm ON images USING gin (LOWER(title) gin_trgm_ops);
CREATE INDEX idx_images_file_name_trgm ON images USING gin (LOWER(file_name) gin_trgm_ops);

-- Tag dictionary
CREATE TABLE tags
(
    id   BIGSERIAL PRIMARY KEY,
    name TEXT NOT NULL UNIQUE,
    type TEXT NOT NULL DEFAULT 'general'
);

CREATE INDEX idx_tags_name_lower_prefix ON tags (LOWER(name) varchar_pattern_ops);
CREATE INDEX idx_tags_name_trgm ON tags USING gin (LOWER(name) gin_trgm_ops);

-- Many-to-many image <-> tag relation
CREATE TABLE image_tag_relation
(
    id          BIGSERIAL PRIMARY KEY,
    image_id    BIGINT           NOT NULL REFERENCES images (id) ON DELETE CASCADE,
    tag_id      BIGINT           NOT NULL REFERENCES tags (id) ON DELETE CASCADE,
    score       DOUBLE PRECISION NOT NULL DEFAULT 1.0,
    source_type VARCHAR(16)      NOT NULL DEFAULT 'MANUAL',
    UNIQUE (image_id, tag_id),
    CONSTRAINT chk_itr_source_type CHECK (source_type IN ('MANUAL', 'AI'))
);

CREATE INDEX idx_itr_tag_image ON image_tag_relation (tag_id, image_id);

-- Multi-model vector embeddings with partial expression HNSW indexes
CREATE TABLE image_embeddings
(
    image_id      BIGINT      NOT NULL REFERENCES images (id) ON DELETE CASCADE,
    model_id      TEXT        NOT NULL,
    embedding     vector,
    status        VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    error_message TEXT,
    computed_at   TIMESTAMPTZ,
    PRIMARY KEY (image_id, model_id),
    CONSTRAINT chk_image_embeddings_status CHECK (status IN ('PENDING', 'PROCESSING', 'READY', 'FAILED'))
);

CREATE INDEX idx_image_embeddings_model_status ON image_embeddings (model_id, status, image_id);

CREATE INDEX idx_emb_siglip2_b16_224_hnsw
    ON image_embeddings USING hnsw ((embedding::vector(768)) vector_cosine_ops)
    WITH (m = 16, ef_construction = 64)
    WHERE model_id = 'siglip2-base-patch16-224' AND status = 'READY' AND embedding IS NOT NULL;

CREATE INDEX idx_emb_clip_b32_hnsw
    ON image_embeddings USING hnsw ((embedding::vector(512)) vector_cosine_ops)
    WITH (m = 16, ef_construction = 64)
    WHERE model_id = 'clip-vit-base-patch32' AND status = 'READY' AND embedding IS NOT NULL;

-- Persistent lease-based analysis job queue
CREATE TABLE analysis_jobs
(
    id            BIGSERIAL PRIMARY KEY,
    image_id      BIGINT      NOT NULL REFERENCES images (id) ON DELETE CASCADE,
    capability    VARCHAR(16) NOT NULL,
    model_id      TEXT        NOT NULL,
    status        VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    attempts      INTEGER     NOT NULL DEFAULT 0,
    next_retry_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    locked_by     TEXT,
    locked_until  TIMESTAMPTZ,
    error_message TEXT,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    completed_at  TIMESTAMPTZ,
    CONSTRAINT chk_analysis_jobs_capability CHECK (capability IN ('TAGS', 'VECTORS')),
    CONSTRAINT chk_analysis_jobs_status CHECK (status IN ('PENDING', 'RUNNING', 'COMPLETED', 'FAILED'))
);

CREATE UNIQUE INDEX ux_analysis_jobs_active
    ON analysis_jobs (image_id, capability, model_id)
    WHERE status IN ('PENDING', 'RUNNING');

CREATE INDEX idx_analysis_jobs_claim
    ON analysis_jobs (status, next_retry_at, created_at);

-- Minimal runtime settings
CREATE TABLE system_settings
(
    setting_key   TEXT PRIMARY KEY,
    setting_value TEXT NOT NULL DEFAULT ''
);

INSERT INTO system_settings (setting_key, setting_value)
VALUES ('app.site-title', '智能数字资产管理系统'),
       ('analysis.tag-threshold', '0.61'),
       ('model.active-embedding-id', ''),
       ('model.active-tagger-id', ''),
       ('model.hf-endpoint', ''),
       ('auth.initialized', 'false'),
       ('auth.password-hash', ''),
       ('auth.jwt-secret', '')
ON CONFLICT (setting_key) DO NOTHING;
