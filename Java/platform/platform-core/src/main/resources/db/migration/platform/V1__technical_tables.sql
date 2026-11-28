-- Technical tables repeated in every service schema (Phase 3 Rev 2, Section 2).
-- Each service runs this script inside its own schema, under its own Flyway history.
-- Scripts are immutable once they have run in any shared environment: fixes go in new versions.
--
-- Conventions (Phase 3, Section 1): ids are application-generated UUIDv7 in BINARY(16); timestamps are
-- DATETIME(6) in UTC; statuses and codes are checked strings; text is utf8mb4_0900_ai_ci and keys or codes
-- that must match exactly are ascii_bin.

-- Events waiting to be published by the outbox relay (A6). The row is written in the same transaction as
-- the business change it describes; id is also the published eventId.
CREATE TABLE outbox_event (
    id              BINARY(16)    NOT NULL,
    event_type      VARCHAR(100)  CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    event_version   SMALLINT      NOT NULL,
    aggregate_type  VARCHAR(50)   CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    aggregate_id    BINARY(16)    NOT NULL,
    partition_key   VARCHAR(100)  CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    payload         JSON          NOT NULL,
    correlation_id  VARCHAR(64)   CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    created_at      DATETIME(6)   NOT NULL,
    published_at    DATETIME(6)   NULL,
    attempts        INT           NOT NULL DEFAULT 0,
    last_error      VARCHAR(1000) NULL,
    CONSTRAINT pk_outbox_event PRIMARY KEY (id),
    CONSTRAINT ck_outbox_event_version CHECK (event_version > 0),
    CONSTRAINT ck_outbox_event_attempts CHECK (attempts >= 0),
    -- The relay reads unpublished rows in created order; id breaks ties inside one microsecond.
    INDEX ix_outbox_event_relay (published_at, created_at, id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- One active relay per service, through a renewable lease with a fencing token (M9).
CREATE TABLE outbox_relay_lease (
    relay_name      VARCHAR(50)   CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    owner_instance  VARCHAR(100)  NOT NULL,
    lease_until     DATETIME(6)   NOT NULL,
    fencing_token   BIGINT        NOT NULL,
    CONSTRAINT pk_outbox_relay_lease PRIMARY KEY (relay_name),
    CONSTRAINT ck_outbox_relay_lease_token CHECK (fencing_token >= 0)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Published events older than 30 days (M10). Kept until retention is decided with the CA; nothing is
-- deleted before then, and the runtime user is granted no DELETE on this table.
CREATE TABLE outbox_event_archive (
    id              BINARY(16)    NOT NULL,
    event_type      VARCHAR(100)  CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    event_version   SMALLINT      NOT NULL,
    aggregate_type  VARCHAR(50)   CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    aggregate_id    BINARY(16)    NOT NULL,
    partition_key   VARCHAR(100)  CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    payload         JSON          NOT NULL,
    correlation_id  VARCHAR(64)   CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    created_at      DATETIME(6)   NOT NULL,
    published_at    DATETIME(6)   NULL,
    attempts        INT           NOT NULL,
    last_error      VARCHAR(1000) NULL,
    archived_at     DATETIME(6)   NOT NULL,
    CONSTRAINT pk_outbox_event_archive PRIMARY KEY (id),
    INDEX ix_outbox_event_archive_replay (event_type, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Consumer de-duplication. Written in the same transaction as the handler's side effect, so a repeated
-- event fails on the key and is skipped.
CREATE TABLE processed_event (
    event_id        BINARY(16)    NOT NULL,
    consumer        VARCHAR(100)  CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    processed_at    DATETIME(6)   NOT NULL,
    CONSTRAINT pk_processed_event PRIMARY KEY (event_id, consumer)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- API-level de-duplication for unsafe calls (bill finalize, GRN post, stock receipt, cost adjustment,
-- dispatch, receipt). A reused key with a different body hash is rejected; rows are kept 30 days.
CREATE TABLE idempotency_request (
    idempotency_key VARCHAR(100)  CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    request_hash    BINARY(32)    NOT NULL,
    response_status SMALLINT      NULL,
    response_body   JSON          NULL,
    resource_type   VARCHAR(50)   CHARACTER SET ascii COLLATE ascii_bin NULL,
    resource_id     BINARY(16)    NULL,
    created_at      DATETIME(6)   NOT NULL,
    expires_at      DATETIME(6)   NOT NULL,
    CONSTRAINT pk_idempotency_request PRIMARY KEY (idempotency_key),
    CONSTRAINT ck_idempotency_request_status CHECK (response_status IS NULL OR response_status BETWEEN 100 AND 599),
    CONSTRAINT ck_idempotency_request_expiry CHECK (expires_at > created_at),
    INDEX ix_idempotency_request_expiry (expires_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Document number series (A11). Definitions are owned by master-data and replicated to each service by
-- event; counters live only in the issuing service.
-- [UNRESOLVED-TAX-RULE] format_pattern, its length limit and the reset rule need CA confirmation, so no
-- series rows are seeded and no format is assumed.
-- [UNRESOLVED-GST] scope_tax_registration_id is used if B1 is answered "several GSTINs".
CREATE TABLE document_series (
    id                        BINARY(16)   NOT NULL,
    document_type             VARCHAR(40)  CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    scope_location_id         BINARY(16)   NULL,
    scope_tax_registration_id BINARY(16)   NULL,
    format_pattern            VARCHAR(50)  NOT NULL,
    reset_policy              VARCHAR(20)  CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    is_active                 BOOLEAN      NOT NULL,
    created_at                DATETIME(6)  NOT NULL,
    created_by                BINARY(16)   NOT NULL,
    updated_at                DATETIME(6)  NOT NULL,
    updated_by                BINARY(16)   NOT NULL,
    version                   INT          NOT NULL DEFAULT 0,
    CONSTRAINT pk_document_series PRIMARY KEY (id),
    CONSTRAINT ck_document_series_reset CHECK (reset_policy IN ('FINANCIAL_YEAR', 'NEVER')),
    INDEX ix_document_series_type (document_type, is_active)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Gap-free counter per series and period. Allocation is SELECT ... FOR UPDATE, increment and document
-- insert in one transaction; a rolled-back document releases its number.
CREATE TABLE document_counter (
    series_id   BINARY(16)   NOT NULL,
    period_key  VARCHAR(10)  CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    next_value  BIGINT       NOT NULL,
    updated_at  DATETIME(6)  NOT NULL,
    CONSTRAINT pk_document_counter PRIMARY KEY (series_id, period_key),
    CONSTRAINT fk_document_counter_series FOREIGN KEY (series_id) REFERENCES document_series (id) ON DELETE RESTRICT,
    CONSTRAINT ck_document_counter_next CHECK (next_value > 0)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Who changed what. Append-only: the runtime user can insert and read, never update or delete.
-- changed_fields never holds card numbers or phone numbers in clear.
CREATE TABLE audit_log (
    id                 BINARY(16)   NOT NULL,
    entity_type        VARCHAR(50)  CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    entity_id          BINARY(16)   NOT NULL,
    action             VARCHAR(30)  CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    from_status        VARCHAR(30)  CHARACTER SET ascii COLLATE ascii_bin NULL,
    to_status          VARCHAR(30)  CHARACTER SET ascii COLLATE ascii_bin NULL,
    reason_code        VARCHAR(40)  CHARACTER SET ascii COLLATE ascii_bin NULL,
    remarks            VARCHAR(500) NULL,
    actor_id           BINARY(16)   NOT NULL,
    actor_location_id  BINARY(16)   NULL,
    changed_fields     JSON         NULL,
    correlation_id     VARCHAR(64)  CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    created_at         DATETIME(6)  NOT NULL,
    CONSTRAINT pk_audit_log PRIMARY KEY (id),
    INDEX ix_audit_log_entity (entity_type, entity_id),
    INDEX ix_audit_log_created (created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
