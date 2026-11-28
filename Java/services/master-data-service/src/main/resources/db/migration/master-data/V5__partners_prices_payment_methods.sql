-- Vendors, selling prices and payment methods (Phase 3, Section 3.2; L4 and L6 master parts).
-- Customers belong to inventory-sales (Phase 3 decision) and are not here.
-- Conventions as V2: UUIDv7 BINARY(16), codes ascii_bin, UTC DATETIME(6), audit fields, version, no deletes.

-- [UNRESOLVED-GST] gstin is stored as entered, without structure or checksum validation, until the CA
-- confirms the rules. No tax treatment is derived from it.
CREATE TABLE vendor (
    id                  BINARY(16)    NOT NULL,
    code                VARCHAR(20)   CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    name                VARCHAR(200)  NOT NULL,
    contact_person      VARCHAR(120)  NULL,
    phone               VARCHAR(20)   CHARACTER SET ascii COLLATE ascii_bin NULL,
    email               VARCHAR(120)  NULL,
    gstin               VARCHAR(15)   CHARACTER SET ascii COLLATE ascii_bin NULL,
    pan                 CHAR(10)      CHARACTER SET ascii COLLATE ascii_bin NULL,
    state_code          CHAR(2)       CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    address             JSON          NOT NULL,
    payment_terms_days  SMALLINT      NOT NULL DEFAULT 0,
    is_active           BOOLEAN       NOT NULL,
    created_at          DATETIME(6)   NOT NULL,
    created_by          BINARY(16)    NOT NULL,
    updated_at          DATETIME(6)   NOT NULL,
    updated_by          BINARY(16)    NOT NULL,
    version             INT           NOT NULL,
    CONSTRAINT pk_vendor PRIMARY KEY (id),
    CONSTRAINT uk_vendor_code UNIQUE (code),
    CONSTRAINT ck_vendor_terms CHECK (payment_terms_days BETWEEN 0 AND 365),
    CONSTRAINT ck_vendor_version CHECK (version >= 0),
    INDEX ix_vendor_name (name)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- How a customer pays at the counter. Seeded with the Phase 3 set; more can be added and deactivated.
-- [PENDING-P5] Card and UPI terminal integration is not built: the cashier enters the reference.
CREATE TABLE payment_method (
    id                  BINARY(16)    NOT NULL,
    code                VARCHAR(20)   CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    name                VARCHAR(60)   NOT NULL,
    kind                VARCHAR(20)   CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    requires_reference  BOOLEAN       NOT NULL,
    sort_order          SMALLINT      NOT NULL,
    is_active           BOOLEAN       NOT NULL,
    created_at          DATETIME(6)   NOT NULL,
    created_by          BINARY(16)    NOT NULL,
    updated_at          DATETIME(6)   NOT NULL,
    updated_by          BINARY(16)    NOT NULL,
    version             INT           NOT NULL,
    CONSTRAINT pk_payment_method PRIMARY KEY (id),
    CONSTRAINT uk_payment_method_code UNIQUE (code),
    CONSTRAINT ck_payment_method_kind CHECK (kind IN ('CASH', 'CARD', 'UPI', 'CREDIT_NOTE', 'OTHER')),
    CONSTRAINT ck_payment_method_version CHECK (version >= 0)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

INSERT INTO payment_method (id, code, name, kind, requires_reference, sort_order, is_active, created_at, created_by, updated_at, updated_by, version) VALUES
    (UUID_TO_BIN('019ac9a0-0000-7000-8000-000000000201'), 'CASH', 'Cash', 'CASH', FALSE, 1, TRUE, '2026-11-28 00:00:00', UUID_TO_BIN('00000000-0000-0000-0000-000000000000'), '2026-11-28 00:00:00', UUID_TO_BIN('00000000-0000-0000-0000-000000000000'), 0),
    (UUID_TO_BIN('019ac9a0-0000-7000-8000-000000000202'), 'CARD', 'Card', 'CARD', TRUE, 2, TRUE, '2026-11-28 00:00:00', UUID_TO_BIN('00000000-0000-0000-0000-000000000000'), '2026-11-28 00:00:00', UUID_TO_BIN('00000000-0000-0000-0000-000000000000'), 0),
    (UUID_TO_BIN('019ac9a0-0000-7000-8000-000000000203'), 'UPI', 'UPI', 'UPI', TRUE, 3, TRUE, '2026-11-28 00:00:00', UUID_TO_BIN('00000000-0000-0000-0000-000000000000'), '2026-11-28 00:00:00', UUID_TO_BIN('00000000-0000-0000-0000-000000000000'), 0),
    (UUID_TO_BIN('019ac9a0-0000-7000-8000-000000000204'), 'CREDIT_NOTE', 'Credit note', 'CREDIT_NOTE', TRUE, 4, TRUE, '2026-11-28 00:00:00', UUID_TO_BIN('00000000-0000-0000-0000-000000000000'), '2026-11-28 00:00:00', UUID_TO_BIN('00000000-0000-0000-0000-000000000000'), 0);

-- Selling prices, append-only: a change is a new row with a later effective date. A location row overrides
-- the all-locations row (location_id NULL) from its effective date. Prices include any tax
-- ([PENDING-P2]: no tax is split out until the tax rules are approved). A price may not exceed the MRP.
CREATE TABLE selling_price (
    id              BINARY(16)     NOT NULL,
    variant_id      BINARY(16)     NOT NULL,
    location_id     BINARY(16)     NULL,
    price           DECIMAL(18,2)  NOT NULL,
    effective_from  DATE           NOT NULL,
    created_at      DATETIME(6)    NOT NULL,
    created_by      BINARY(16)     NOT NULL,
    -- NULL location as an empty key, so one row per variant, scope and date is enforced.
    location_key    BINARY(16)     GENERATED ALWAYS AS (IFNULL(location_id, 0x00000000000000000000000000000000)) STORED,
    CONSTRAINT pk_selling_price PRIMARY KEY (id),
    CONSTRAINT uk_selling_price_scope_date UNIQUE (variant_id, location_key, effective_from),
    CONSTRAINT fk_selling_price_variant FOREIGN KEY (variant_id) REFERENCES variant (id) ON DELETE RESTRICT,
    CONSTRAINT fk_selling_price_location FOREIGN KEY (location_id) REFERENCES location (id) ON DELETE RESTRICT,
    CONSTRAINT ck_selling_price_positive CHECK (price > 0),
    INDEX ix_selling_price_location (location_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
