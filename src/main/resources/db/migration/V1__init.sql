CREATE TABLE IF NOT EXISTS devices (
    device_id    TEXT PRIMARY KEY,
    online       BOOLEAN NOT NULL DEFAULT FALSE,
    battery      INT,
    last_seen_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS alarms (
    alarm_id     TEXT PRIMARY KEY,
    device_id    TEXT NOT NULL,
    battery      INT,
    state        TEXT NOT NULL DEFAULT 'received',
    received_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    accepted_at  TIMESTAMPTZ,
    escalated_at TIMESTAMPTZ
);
CREATE INDEX IF NOT EXISTS idx_alarms_state ON alarms(state, received_at DESC);

CREATE TABLE IF NOT EXISTS events (
    id         BIGSERIAL PRIMARY KEY,
    kind       TEXT NOT NULL,
    device_id  TEXT,
    payload    JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_events_created ON events(created_at DESC);
CREATE INDEX IF NOT EXISTS idx_events_kind ON events(kind, created_at DESC);

CREATE TABLE IF NOT EXISTS audio_files (
    file_name    TEXT PRIMARY KEY,
    device_id    TEXT,
    duration_sec DOUBLE PRECISION,
    size_bytes   BIGINT NOT NULL,
    complete     BOOLEAN NOT NULL DEFAULT TRUE,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS clips (
    name         TEXT PRIMARY KEY,
    device_id    TEXT NOT NULL,
    size_bytes   BIGINT NOT NULL,
    duration_sec DOUBLE PRECISION,
    content_type TEXT NOT NULL,
    saved_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);