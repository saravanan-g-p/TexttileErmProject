-- Inventory core (Phase 3 Revision 2, Section 5; slice L5): read models fed by master-data events, stock
-- units (rolls, pieces, lots), balances, the append-only stock ledger, moving weighted average cost and
-- stock adjustments. Conventions as every service: UUIDv7 BINARY(16), UTC DATETIME(6), ascii_bin codes.

-- ------------------------------------------------------------------ read models (A7: copies, never joins)

CREATE TABLE rm_location (
    id                  BINARY(16)    NOT NULL,
    code                VARCHAR(32)   CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    name                VARCHAR(120)  NOT NULL,
    location_type       VARCHAR(30)   CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    parent_location_id  BINARY(16)    NULL,
    site_location_id    BINARY(16)    NOT NULL,
    legal_entity_id     BINARY(16)    NOT NULL,
    state_code          CHAR(2)       CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    is_stock_holding    BOOLEAN       NOT NULL,
    is_active           BOOLEAN       NOT NULL,
    source_version      INT           NOT NULL,
    updated_at          DATETIME(6)   NOT NULL,
    CONSTRAINT pk_rm_location PRIMARY KEY (id),
    INDEX ix_rm_location_site (site_location_id, location_type)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE rm_variant (
    id                BINARY(16)     NOT NULL,
    sku               VARCHAR(40)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    size_code         VARCHAR(10)    CHARACTER SET ascii COLLATE ascii_bin NULL,
    colour_code       VARCHAR(20)    CHARACTER SET ascii COLLATE ascii_bin NULL,
    mrp               DECIMAL(18,2)  NULL,
    variant_active    BOOLEAN        NOT NULL,
    variant_version   INT            NOT NULL,
    product_id        BINARY(16)     NOT NULL,
    product_code      VARCHAR(20)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    product_name      VARCHAR(200)   NOT NULL,
    item_type         VARCHAR(20)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    tracking_mode     VARCHAR(10)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    stock_uom         VARCHAR(10)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    is_saleable       BOOLEAN        NOT NULL,
    product_active    BOOLEAN        NOT NULL,
    product_version   INT            NOT NULL,
    category_id       BINARY(16)     NOT NULL,
    category_code     VARCHAR(20)    CHARACTER SET ascii COLLATE ascii_bin NULL,
    brand_code        VARCHAR(20)    CHARACTER SET ascii COLLATE ascii_bin NULL,
    updated_at        DATETIME(6)    NOT NULL,
    CONSTRAINT pk_rm_variant PRIMARY KEY (id),
    CONSTRAINT uk_rm_variant_sku UNIQUE (sku),
    INDEX ix_rm_variant_product (product_id),
    INDEX ix_rm_variant_name (product_name)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Variant-level barcodes (issued 21... and vendor codes) for scanning.
CREATE TABLE rm_barcode (
    code        VARCHAR(30)  CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    variant_id  BINARY(16)   NOT NULL,
    CONSTRAINT pk_rm_barcode PRIMARY KEY (code),
    INDEX ix_rm_barcode_variant (variant_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE rm_price (
    id              BINARY(16)     NOT NULL,
    variant_id      BINARY(16)     NOT NULL,
    location_id     BINARY(16)     NULL,
    price           DECIMAL(18,2)  NOT NULL,
    effective_from  DATE           NOT NULL,
    CONSTRAINT pk_rm_price PRIMARY KEY (id),
    INDEX ix_rm_price_lookup (variant_id, effective_from)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE rm_payment_method (
    id                  BINARY(16)   NOT NULL,
    code                VARCHAR(20)  CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    name                VARCHAR(60)  NOT NULL,
    kind                VARCHAR(20)  CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    requires_reference  BOOLEAN      NOT NULL,
    sort_order          SMALLINT     NOT NULL,
    is_active           BOOLEAN      NOT NULL,
    source_version      INT          NOT NULL,
    CONSTRAINT pk_rm_payment_method PRIMARY KEY (id),
    CONSTRAINT uk_rm_payment_method_code UNIQUE (code)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Same fixed ids and values as master-data V5, so billing works before any change event arrives.
INSERT INTO rm_payment_method (id, code, name, kind, requires_reference, sort_order, is_active, source_version) VALUES
    (UUID_TO_BIN('019ac9a0-0000-7000-8000-000000000201'), 'CASH', 'Cash', 'CASH', FALSE, 1, TRUE, 0),
    (UUID_TO_BIN('019ac9a0-0000-7000-8000-000000000202'), 'CARD', 'Card', 'CARD', TRUE, 2, TRUE, 0),
    (UUID_TO_BIN('019ac9a0-0000-7000-8000-000000000203'), 'UPI', 'UPI', 'UPI', TRUE, 3, TRUE, 0),
    (UUID_TO_BIN('019ac9a0-0000-7000-8000-000000000204'), 'CREDIT_NOTE', 'Credit note', 'CREDIT_NOTE', TRUE, 4, TRUE, 0);

-- ------------------------------------------------------------------ stock

-- A roll, a high-value piece or a lot, with its own label (EAN-13 starting 22, decision D6). Quantities are
-- in the product's stock unit (metres for rolls). Cutting a roll for a transfer creates a child roll.
-- unit_cost is the cost per stock unit of this unit (roll cost per roll, provisional valuation).
CREATE TABLE stock_unit (
    id                BINARY(16)     NOT NULL,
    label_code        CHAR(13)       CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    variant_id        BINARY(16)     NOT NULL,
    unit_type         VARCHAR(10)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    parent_unit_id    BINARY(16)     NULL,
    lot_number        VARCHAR(40)    NULL,
    initial_quantity  DECIMAL(18,3)  NOT NULL,
    unit_cost         DECIMAL(18,4)  NOT NULL,
    source_type       VARCHAR(30)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    source_id         BINARY(16)     NOT NULL,
    created_at        DATETIME(6)    NOT NULL,
    CONSTRAINT pk_stock_unit PRIMARY KEY (id),
    CONSTRAINT uk_stock_unit_label UNIQUE (label_code),
    CONSTRAINT fk_stock_unit_parent FOREIGN KEY (parent_unit_id) REFERENCES stock_unit (id) ON DELETE RESTRICT,
    CONSTRAINT ck_stock_unit_type CHECK (unit_type IN ('ROLL', 'PIECE', 'LOT')),
    CONSTRAINT ck_stock_unit_label CHECK (label_code REGEXP '^22[0-9]{11}$'),
    CONSTRAINT ck_stock_unit_quantity CHECK (initial_quantity > 0),
    CONSTRAINT ck_stock_unit_cost CHECK (unit_cost >= 0),
    INDEX ix_stock_unit_variant (variant_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE label_counter (
    prefix      CHAR(2)      CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    next_value  BIGINT       NOT NULL,
    updated_at  DATETIME(6)  NOT NULL,
    CONSTRAINT pk_label_counter PRIMARY KEY (prefix),
    CONSTRAINT ck_label_counter_next CHECK (next_value BETWEEN 1 AND 9999999999)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
INSERT INTO label_counter (prefix, next_value, updated_at) VALUES ('22', 1, '2026-11-28 00:00:00');

-- Quantity on hand per location, variant and stock unit (the nil id for untracked goods). Never negative:
-- the database refuses it even if a bug in the service tried.
CREATE TABLE stock_balance (
    location_id     BINARY(16)     NOT NULL,
    variant_id      BINARY(16)     NOT NULL,
    stock_unit_key  BINARY(16)     NOT NULL,
    quantity        DECIMAL(18,3)  NOT NULL,
    updated_at      DATETIME(6)    NOT NULL,
    CONSTRAINT pk_stock_balance PRIMARY KEY (location_id, variant_id, stock_unit_key),
    CONSTRAINT ck_stock_balance_non_negative CHECK (quantity >= 0),
    INDEX ix_stock_balance_variant (variant_id),
    INDEX ix_stock_balance_unit (stock_unit_key)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- [PROVISIONAL] Moving weighted average per variant across the company, used for untracked goods and for
-- valuation. Tracked units carry their own unit cost.
CREATE TABLE variant_cost (
    variant_id    BINARY(16)     NOT NULL,
    quantity      DECIMAL(18,3)  NOT NULL,
    total_value   DECIMAL(18,4)  NOT NULL,
    average_cost  DECIMAL(18,4)  NOT NULL,
    updated_at    DATETIME(6)    NOT NULL,
    CONSTRAINT pk_variant_cost PRIMARY KEY (variant_id),
    CONSTRAINT ck_variant_cost_non_negative CHECK (quantity >= 0 AND average_cost >= 0)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Every stock movement, append-only (the runtime user has no UPDATE or DELETE). One row per location,
-- variant and stock unit touched. quantity is signed: receipts positive, issues negative.
CREATE TABLE stock_ledger (
    id               BINARY(16)     NOT NULL,
    posted_at        DATETIME(6)    NOT NULL,
    business_date    DATE           NOT NULL,
    location_id      BINARY(16)     NOT NULL,
    variant_id       BINARY(16)     NOT NULL,
    stock_unit_id    BINARY(16)     NULL,
    movement_type    VARCHAR(30)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    quantity         DECIMAL(18,3)  NOT NULL,
    unit_cost        DECIMAL(18,4)  NOT NULL,
    value            DECIMAL(18,4)  NOT NULL,
    balance_after    DECIMAL(18,3)  NOT NULL,
    source_type      VARCHAR(30)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    source_id        BINARY(16)     NOT NULL,
    source_number    VARCHAR(50)    NULL,
    reason_code      VARCHAR(40)    CHARACTER SET ascii COLLATE ascii_bin NULL,
    created_by       BINARY(16)     NOT NULL,
    correlation_id   VARCHAR(64)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    CONSTRAINT pk_stock_ledger PRIMARY KEY (id),
    CONSTRAINT ck_stock_ledger_type CHECK (movement_type IN ('OPENING', 'GRN_RECEIPT', 'QC_REJECT', 'PURCHASE_RETURN',
        'SALE', 'SALE_RETURN', 'TRANSFER_OUT', 'TRANSFER_IN', 'TRANSIT_SHORTAGE', 'ADJUSTMENT_IN', 'ADJUSTMENT_OUT',
        'PRODUCTION_ISSUE', 'PRODUCTION_RECEIPT', 'UNIT_SPLIT_OUT', 'UNIT_SPLIT_IN')),
    CONSTRAINT ck_stock_ledger_quantity CHECK (quantity <> 0),
    INDEX ix_stock_ledger_item (variant_id, location_id, posted_at),
    INDEX ix_stock_ledger_location_date (location_id, business_date),
    INDEX ix_stock_ledger_source (source_type, source_id),
    INDEX ix_stock_ledger_unit (stock_unit_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- A request to correct stock (count difference, damage, opening stock). Posted only when approved by a
-- user holding inventory.stock.adjust-approve, who may not be the requester.
CREATE TABLE stock_adjustment (
    id             BINARY(16)     NOT NULL,
    number         VARCHAR(50)    NULL,
    location_id    BINARY(16)     NOT NULL,
    reason_code    VARCHAR(40)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    remarks        VARCHAR(500)   NULL,
    status         VARCHAR(20)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    requested_by   BINARY(16)     NOT NULL,
    requested_at   DATETIME(6)    NOT NULL,
    decided_by     BINARY(16)     NULL,
    decided_at     DATETIME(6)    NULL,
    created_at     DATETIME(6)    NOT NULL,
    created_by     BINARY(16)     NOT NULL,
    updated_at     DATETIME(6)    NOT NULL,
    updated_by     BINARY(16)     NOT NULL,
    version        INT            NOT NULL,
    CONSTRAINT pk_stock_adjustment PRIMARY KEY (id),
    CONSTRAINT uk_stock_adjustment_number UNIQUE (number),
    CONSTRAINT ck_stock_adjustment_status CHECK (status IN ('PENDING', 'POSTED', 'REJECTED')),
    CONSTRAINT ck_stock_adjustment_reason CHECK (reason_code IN ('OPENING_STOCK', 'COUNT_DIFFERENCE', 'DAMAGE', 'THEFT', 'FOUND', 'OTHER')),
    INDEX ix_stock_adjustment_location (location_id, status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE stock_adjustment_line (
    id              BINARY(16)     NOT NULL,
    adjustment_id   BINARY(16)     NOT NULL,
    line_no         SMALLINT       NOT NULL,
    variant_id      BINARY(16)     NOT NULL,
    stock_unit_id   BINARY(16)     NULL,
    quantity        DECIMAL(18,3)  NOT NULL,
    unit_cost       DECIMAL(18,4)  NULL,
    lot_number      VARCHAR(40)    NULL,
    CONSTRAINT pk_stock_adjustment_line PRIMARY KEY (id),
    CONSTRAINT uk_stock_adjustment_line UNIQUE (adjustment_id, line_no),
    CONSTRAINT fk_stock_adjustment_line_header FOREIGN KEY (adjustment_id) REFERENCES stock_adjustment (id) ON DELETE RESTRICT,
    CONSTRAINT ck_stock_adjustment_line_quantity CHECK (quantity <> 0)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
