-- Schema of the transactional outbox table. Every service that uses libs/outbox copies this into
-- its OWN Flyway migration (database-per-service: each service has its own outbox table in its own
-- database). The lib's integration test runs this same file, so it cannot drift from what is tested.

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

-- The relay only ever asks for "oldest rows not published and not failed". A partial index keeps
-- that lookup small no matter how many already-published rows are waiting for cleanup.
CREATE INDEX idx_outbox_events_pending ON outbox_events (id)
    WHERE published_at IS NULL AND failed_at IS NULL;
