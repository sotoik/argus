-- SHA-256 of the secret that may upload source maps. The key itself is shown once and not stored.
ALTER TABLE projects ADD COLUMN upload_key_hash TEXT;

-- One row per built file and release. Content is the map as gzipped JSON.
CREATE TABLE source_maps (
    id           BIGSERIAL PRIMARY KEY,
    project_id   BIGINT      NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    release      TEXT        NOT NULL,
    file         TEXT        NOT NULL, -- path of the built file, like /assets/app.3f2a1c.js
    content      BYTEA       NOT NULL,
    uploaded_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (project_id, release, file)
);

-- It is compressed already, so Postgres should not spend time trying again.
ALTER TABLE source_maps ALTER COLUMN content SET STORAGE EXTERNAL;
