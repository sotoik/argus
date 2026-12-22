CREATE TABLE projects (
    id          BIGSERIAL PRIMARY KEY,
    name        TEXT        NOT NULL,
    public_key  TEXT        NOT NULL UNIQUE,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- One row per distinct problem. Many events collapse into one issue via the fingerprint.
CREATE TABLE issues (
    id           BIGSERIAL PRIMARY KEY,
    project_id   BIGINT      NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    fingerprint  TEXT        NOT NULL,
    title        TEXT        NOT NULL,
    culprit      TEXT,
    level        TEXT        NOT NULL,
    status       TEXT        NOT NULL DEFAULT 'UNRESOLVED',
    first_seen   TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_seen    TIMESTAMPTZ NOT NULL DEFAULT now(),
    event_count  BIGINT      NOT NULL DEFAULT 1,
    UNIQUE (project_id, fingerprint)
);

CREATE INDEX issues_project_last_seen_idx ON issues (project_id, last_seen DESC);

-- One row per occurrence. The full SDK payload is kept as JSONB.
CREATE TABLE events (
    id           UUID PRIMARY KEY,
    project_id   BIGINT      NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    issue_id     BIGINT      NOT NULL REFERENCES issues (id) ON DELETE CASCADE,
    received_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    payload      JSONB       NOT NULL
);

CREATE INDEX events_issue_received_idx ON events (issue_id, received_at DESC);
