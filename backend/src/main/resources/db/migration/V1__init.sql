-- V1__init.sql
-- Baseline schema for the stop-loss claims monitor.
--
-- Conventions (per CLAUDE.md):
--   * Singular, snake_case table names.
--   * Money as BIGINT cents. Never floating point for currency.
--   * Dates as DATE; timestamps as TIMESTAMPTZ.
--   * ON DELETE RESTRICT on reference-data FKs; CASCADE only where the
--     child has no meaning without its parent (claim_version, errors).
--   * Table "group" would collide with the SQL reserved word GROUP, so
--     employer groups live in employer_group. "user" is likewise
--     reserved; application users live in app_user.

CREATE TABLE employer_group (
    id          BIGSERIAL PRIMARY KEY,
    external_id VARCHAR(32)  NOT NULL UNIQUE,
    name        VARCHAR(200) NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE policy_year (
    id                        BIGSERIAL PRIMARY KEY,
    group_id                  BIGINT       NOT NULL REFERENCES employer_group(id) ON DELETE RESTRICT,
    start_date                DATE         NOT NULL,
    end_date                  DATE         NOT NULL,
    specific_deductible_cents BIGINT       NOT NULL CHECK (specific_deductible_cents > 0),
    created_at                TIMESTAMPTZ  NOT NULL DEFAULT now(),
    UNIQUE (group_id, start_date),
    CHECK (end_date > start_date)
);
CREATE INDEX idx_policy_year_group       ON policy_year (group_id);
CREATE INDEX idx_policy_year_group_range ON policy_year (group_id, start_date, end_date);

CREATE TABLE member (
    id            BIGSERIAL PRIMARY KEY,
    group_id      BIGINT       NOT NULL REFERENCES employer_group(id) ON DELETE RESTRICT,
    external_id   VARCHAR(64)  NOT NULL,
    first_name    VARCHAR(100),
    last_name     VARCHAR(100),
    date_of_birth DATE,
    relationship  VARCHAR(20),
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    UNIQUE (group_id, external_id)
);
CREATE INDEX idx_member_group ON member (group_id);

-- A laser is a per-member override of the group's deductible for a
-- specific policy year.
CREATE TABLE laser (
    id                        BIGSERIAL PRIMARY KEY,
    group_id                  BIGINT       NOT NULL REFERENCES employer_group(id) ON DELETE RESTRICT,
    member_id                 BIGINT       NOT NULL REFERENCES member(id)          ON DELETE RESTRICT,
    policy_year_id            BIGINT       NOT NULL REFERENCES policy_year(id)     ON DELETE RESTRICT,
    specific_deductible_cents BIGINT       NOT NULL CHECK (specific_deductible_cents > 0),
    created_at                TIMESTAMPTZ  NOT NULL DEFAULT now(),
    UNIQUE (member_id, policy_year_id)
);
CREATE INDEX idx_laser_group ON laser (group_id);

CREATE TABLE app_user (
    id            BIGSERIAL PRIMARY KEY,
    email         VARCHAR(200) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    role          VARCHAR(20)  NOT NULL CHECK (role IN ('ANALYST', 'BROKER')),
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- Join table for broker tenancy: which groups a (broker) user can see.
CREATE TABLE user_group_access (
    user_id  BIGINT NOT NULL REFERENCES app_user(id)       ON DELETE CASCADE,
    group_id BIGINT NOT NULL REFERENCES employer_group(id) ON DELETE CASCADE,
    PRIMARY KEY (user_id, group_id)
);
CREATE INDEX idx_user_group_access_group ON user_group_access (group_id);

-- One row per uploaded claims CSV. content_hash makes re-upload a no-op.
CREATE TABLE claim_file (
    id                  BIGSERIAL PRIMARY KEY,
    group_id            BIGINT       NOT NULL REFERENCES employer_group(id) ON DELETE RESTRICT,
    filename            VARCHAR(255) NOT NULL,
    content_hash        VARCHAR(64)  NOT NULL UNIQUE,
    uploaded_by_user_id BIGINT       REFERENCES app_user(id) ON DELETE SET NULL,
    uploaded_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    row_count_total     INT          NOT NULL DEFAULT 0,
    row_count_loaded    INT          NOT NULL DEFAULT 0,
    row_count_ignored   INT          NOT NULL DEFAULT 0,
    row_count_error     INT          NOT NULL DEFAULT 0
);
CREATE INDEX idx_claim_file_group       ON claim_file (group_id);
CREATE INDEX idx_claim_file_uploaded_at ON claim_file (uploaded_at DESC);

-- A claim is identified by (group, external claim id). Versions hang off it.
CREATE TABLE claim (
    id          BIGSERIAL PRIMARY KEY,
    group_id    BIGINT       NOT NULL REFERENCES employer_group(id) ON DELETE RESTRICT,
    external_id VARCHAR(64)  NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    UNIQUE (group_id, external_id)
);
CREATE INDEX idx_claim_group ON claim (group_id);

-- One row per version of a claim. Newest version wins; row_hash catches
-- same-version-different-values conflicts.
CREATE TABLE claim_version (
    id             BIGSERIAL PRIMARY KEY,
    claim_id       BIGINT       NOT NULL REFERENCES claim(id)        ON DELETE CASCADE,
    version        INT          NOT NULL CHECK (version >= 0),
    member_id      BIGINT       NOT NULL REFERENCES member(id)       ON DELETE RESTRICT,
    service_date   DATE         NOT NULL,
    paid_date      DATE,
    amount_cents   BIGINT       NOT NULL,
    status         VARCHAR(40),
    is_void        BOOLEAN      NOT NULL DEFAULT FALSE,
    -- NULL when service date falls outside any policy year for the group.
    policy_year_id BIGINT       REFERENCES policy_year(id)           ON DELETE RESTRICT,
    source_file_id BIGINT       NOT NULL REFERENCES claim_file(id)   ON DELETE RESTRICT,
    row_hash       VARCHAR(64)  NOT NULL,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    UNIQUE (claim_id, version)
);
CREATE INDEX idx_claim_version_member_year  ON claim_version (member_id, policy_year_id);
CREATE INDEX idx_claim_version_source_file  ON claim_version (source_file_id);

-- Rows that failed to load, surfaced back to the analyst.
CREATE TABLE claim_row_error (
    id             BIGSERIAL PRIMARY KEY,
    source_file_id BIGINT       NOT NULL REFERENCES claim_file(id) ON DELETE CASCADE,
    row_number     INT          NOT NULL,
    reason         VARCHAR(500) NOT NULL,
    raw_content    TEXT,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_claim_row_error_file ON claim_row_error (source_file_id);

-- Alerts: at most one per (member, policy year, threshold).
CREATE TABLE alert (
    id                       BIGSERIAL PRIMARY KEY,
    member_id                BIGINT       NOT NULL REFERENCES member(id)       ON DELETE RESTRICT,
    policy_year_id           BIGINT       NOT NULL REFERENCES policy_year(id)  ON DELETE RESTRICT,
    threshold                INT          NOT NULL CHECK (threshold IN (50, 75, 100)),
    status                   VARCHAR(20)  NOT NULL DEFAULT 'OPEN'
                              CHECK (status IN ('OPEN', 'ACKNOWLEDGED')),
    spend_cents_at_fire      BIGINT       NOT NULL,
    deductible_cents_at_fire BIGINT       NOT NULL,
    fired_at                 TIMESTAMPTZ  NOT NULL DEFAULT now(),
    acknowledged_by_user_id  BIGINT       REFERENCES app_user(id) ON DELETE SET NULL,
    acknowledged_at          TIMESTAMPTZ,
    note                     TEXT,
    UNIQUE (member_id, policy_year_id, threshold)
);
CREATE INDEX idx_alert_status   ON alert (status);
CREATE INDEX idx_alert_fired_at ON alert (fired_at DESC);
