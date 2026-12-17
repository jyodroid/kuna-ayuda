-- Quake push alerts (services/QuakeAlertService). One row per (event, country) the alert pipeline
-- evaluated: the decision, WHY (the gates that failed), and the numbers needed to tune the thresholds
-- during the dry-run phase (predicted intensity, cells/topics it would reach, feed latency).
-- Also the dedupe record: an event is alerted once, and again only if its magnitude is revised ≥ 0.5.
-- No user data: targeting is by FCM topic (coarse grid cell), so nothing here identifies anyone.
CREATE TABLE quake_alerts (
    event_id           VARCHAR(80)      NOT NULL,
    country            VARCHAR(2)       NOT NULL,
    source             VARCHAR(20)      NOT NULL,
    magnitude          DOUBLE PRECISION,
    depth_km           DOUBLE PRECISION,
    latitude           DOUBLE PRECISION NOT NULL,
    longitude          DOUBLE PRECISION NOT NULL,
    place              VARCHAR(300),
    origin_time        TIMESTAMP        NOT NULL,
    first_seen_at      TIMESTAMP        NOT NULL,   -- first_seen_at - origin_time = feed latency
    decided_at         TIMESTAMP        NOT NULL,
    decision           VARCHAR(10)      NOT NULL,   -- ALERT | UPDATE | SKIP
    reason             VARCHAR(300),                -- failed gates, e.g. "stale 14m; unconfirmed"
    max_mmi            DOUBLE PRECISION,
    cell_count         INTEGER          NOT NULL DEFAULT 0,
    topic_count        INTEGER          NOT NULL DEFAULT 0,
    alerted_magnitude  DOUBLE PRECISION,            -- magnitude at the last ALERT/UPDATE; null = never
    dry_run            BOOLEAN          NOT NULL,
    PRIMARY KEY (event_id, country)
);

CREATE INDEX idx_quake_alerts_country_decided ON quake_alerts (country, decided_at);
