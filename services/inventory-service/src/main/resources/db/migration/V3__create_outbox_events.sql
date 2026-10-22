CREATE TABLE outbox_events (
                               id            BIGSERIAL PRIMARY KEY,
                               topic         VARCHAR(200) NOT NULL,
                               message_key   VARCHAR(200) NOT NULL,
                               event_type    VARCHAR(300) NOT NULL,
                               payload       JSONB NOT NULL,
                               created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
                               published_at  TIMESTAMPTZ,
                               failed_at     TIMESTAMPTZ,
                               last_error    TEXT
);

CREATE INDEX idx_outbox_events_pending ON outbox_events (id)
    WHERE published_at IS NULL AND failed_at IS NULL;