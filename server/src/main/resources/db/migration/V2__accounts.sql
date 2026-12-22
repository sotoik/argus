CREATE TABLE users (
    id             BIGSERIAL PRIMARY KEY,
    email          TEXT        NOT NULL UNIQUE, -- always stored in lower case
    password_hash  TEXT        NOT NULL,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Nullable only for projects created before accounts existed. The first person
-- to sign up takes those over (see AccountStore.create).
ALTER TABLE projects ADD COLUMN owner_id BIGINT REFERENCES users (id) ON DELETE CASCADE;

CREATE INDEX projects_owner_idx ON projects (owner_id);
