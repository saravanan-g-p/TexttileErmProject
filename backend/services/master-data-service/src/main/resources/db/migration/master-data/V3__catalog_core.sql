-- Catalog core, slice 2 (Phase 3 Revision 2, Section 3.2; slice plan Revision 2): units of measure,
-- categories, brands, products, variants, variant barcodes and unit conversions.
--
-- Numbered V3 in delivery order (decision D2). Phase 3's access (V3) and policy (V4) scripts take the
-- next free numbers when they are built.
--
-- Out of scope (decision D3): hsn_code, tax_rule and product.hsn_code_id are GST classification and wait
-- for an approved GST slice. Pricing, vendors and payment methods have their own slices.
--
-- Conventions as in V2: UUIDv7 BINARY(16) keys, codes in ascii_bin, UTC DATETIME(6), audit fields and a
-- version column, foreign keys ON DELETE RESTRICT, and no physical deletes.

-- Units of measure. Seeded below and read-only through the API (decision D5): a decimals change under
-- existing stock would reinterpret ledger quantities.
CREATE TABLE uom (
    id                BINARY(16)   NOT NULL,
    code              VARCHAR(10)  CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    name              VARCHAR(40)  NOT NULL,
    decimals_allowed  TINYINT      NOT NULL,
    is_active         BOOLEAN      NOT NULL,
    created_at        DATETIME(6)  NOT NULL,
    created_by        BINARY(16)   NOT NULL,
    updated_at        DATETIME(6)  NOT NULL,
    updated_by        BINARY(16)   NOT NULL,
    version           INT          NOT NULL,
    CONSTRAINT pk_uom PRIMARY KEY (id),
    CONSTRAINT uk_uom_code UNIQUE (code),
    CONSTRAINT ck_uom_decimals CHECK (decimals_allowed BETWEEN 0 AND 3),
    CONSTRAINT ck_uom_version CHECK (version >= 0)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- A tree of categories, at most 5 levels deep (checked by the service). The default tracking mode is
-- copied to a new product; changing it never changes existing products.
CREATE TABLE category (
    id                     BINARY(16)    NOT NULL,
    code                   VARCHAR(20)   CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    name                   VARCHAR(120)  NOT NULL,
    parent_id              BINARY(16)    NULL,
    default_tracking_mode  VARCHAR(10)   CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'NONE',
    returns_allowed        BOOLEAN       NOT NULL DEFAULT TRUE,
    is_active              BOOLEAN       NOT NULL,
    created_at             DATETIME(6)   NOT NULL,
    created_by             BINARY(16)    NOT NULL,
    updated_at             DATETIME(6)   NOT NULL,
    updated_by             BINARY(16)    NOT NULL,
    version                INT           NOT NULL,
    CONSTRAINT pk_category PRIMARY KEY (id),
    CONSTRAINT uk_category_code UNIQUE (code),
    CONSTRAINT fk_category_parent FOREIGN KEY (parent_id) REFERENCES category (id) ON DELETE RESTRICT,
    CONSTRAINT ck_category_tracking_mode CHECK (default_tracking_mode IN ('NONE', 'ROLL', 'PIECE', 'LOT')),
    CONSTRAINT ck_category_not_own_parent CHECK (parent_id IS NULL OR parent_id <> id),
    CONSTRAINT ck_category_version CHECK (version >= 0),
    INDEX ix_category_parent (parent_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE brand (
    id            BINARY(16)    NOT NULL,
    code          VARCHAR(20)   CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    name          VARCHAR(120)  NOT NULL,
    is_own_label  BOOLEAN       NOT NULL,
    is_active     BOOLEAN       NOT NULL,
    created_at    DATETIME(6)   NOT NULL,
    created_by    BINARY(16)    NOT NULL,
    updated_at    DATETIME(6)   NOT NULL,
    updated_by    BINARY(16)    NOT NULL,
    version       INT           NOT NULL,
    CONSTRAINT pk_brand PRIMARY KEY (id),
    CONSTRAINT uk_brand_code UNIQUE (code),
    CONSTRAINT ck_brand_version CHECK (version >= 0)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- A style or article. The tracking mode and stock unit never change after creation (decision D4): every
-- ledger quantity is in the stock unit, and the tracking mode decides which stock units exist.
-- ROLL needs stock unit MTR and PIECE needs PCS; that pairing is checked by the service, which knows the
-- unit codes behind the ids.
CREATE TABLE product (
    id                BINARY(16)    NOT NULL,
    code              VARCHAR(20)   CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    name              VARCHAR(200)  NOT NULL,
    category_id       BINARY(16)    NOT NULL,
    brand_id          BINARY(16)    NULL,
    stock_uom_id      BINARY(16)    NOT NULL,
    sales_uom_id      BINARY(16)    NOT NULL,
    purchase_uom_id   BINARY(16)    NOT NULL,
    item_type         VARCHAR(20)   CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    is_saleable       BOOLEAN       NOT NULL,
    is_purchasable    BOOLEAN       NOT NULL,
    is_manufactured   BOOLEAN       NOT NULL,
    tracking_mode     VARCHAR(10)   CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    is_active         BOOLEAN       NOT NULL,
    created_at        DATETIME(6)   NOT NULL,
    created_by        BINARY(16)    NOT NULL,
    updated_at        DATETIME(6)   NOT NULL,
    updated_by        BINARY(16)    NOT NULL,
    version           INT           NOT NULL,
    CONSTRAINT pk_product PRIMARY KEY (id),
    CONSTRAINT uk_product_code UNIQUE (code),
    CONSTRAINT fk_product_category FOREIGN KEY (category_id) REFERENCES category (id) ON DELETE RESTRICT,
    CONSTRAINT fk_product_brand FOREIGN KEY (brand_id) REFERENCES brand (id) ON DELETE RESTRICT,
    CONSTRAINT fk_product_stock_uom FOREIGN KEY (stock_uom_id) REFERENCES uom (id) ON DELETE RESTRICT,
    CONSTRAINT fk_product_sales_uom FOREIGN KEY (sales_uom_id) REFERENCES uom (id) ON DELETE RESTRICT,
    CONSTRAINT fk_product_purchase_uom FOREIGN KEY (purchase_uom_id) REFERENCES uom (id) ON DELETE RESTRICT,
    CONSTRAINT ck_product_item_type CHECK (item_type IN ('FINISHED', 'FABRIC', 'RAW_MATERIAL', 'TRIM')),
    CONSTRAINT ck_product_tracking_mode CHECK (tracking_mode IN ('NONE', 'ROLL', 'PIECE', 'LOT')),
    CONSTRAINT ck_product_has_a_use CHECK (is_saleable OR is_purchasable OR is_manufactured),
    CONSTRAINT ck_product_version CHECK (version >= 0),
    INDEX ix_product_category_active (category_id, is_active),
    INDEX ix_product_brand (brand_id),
    INDEX ix_product_stock_uom (stock_uom_id),
    INDEX ix_product_sales_uom (sales_uom_id),
    INDEX ix_product_purchase_uom (purchase_uom_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- A sellable SKU (size x colour). Size and colour are '' rather than NULL when a product has none, because
-- MySQL lets many NULLs share a unique key, which would allow duplicate variants.
CREATE TABLE variant (
    id           BINARY(16)     NOT NULL,
    product_id   BINARY(16)     NOT NULL,
    sku_code     VARCHAR(40)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    size_code    VARCHAR(10)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT '',
    colour_code  VARCHAR(20)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT '',
    attributes   JSON           NULL,
    mrp          DECIMAL(18,2)  NULL,
    is_active    BOOLEAN        NOT NULL,
    created_at   DATETIME(6)    NOT NULL,
    created_by   BINARY(16)     NOT NULL,
    updated_at   DATETIME(6)    NOT NULL,
    updated_by   BINARY(16)     NOT NULL,
    version      INT            NOT NULL,
    CONSTRAINT pk_variant PRIMARY KEY (id),
    CONSTRAINT uk_variant_sku UNIQUE (sku_code),
    CONSTRAINT uk_variant_product_size_colour UNIQUE (product_id, size_code, colour_code),
    CONSTRAINT fk_variant_product FOREIGN KEY (product_id) REFERENCES product (id) ON DELETE RESTRICT,
    -- Decision D8: MRP is optional, but never zero or negative when given.
    CONSTRAINT ck_variant_mrp CHECK (mrp IS NULL OR mrp > 0),
    CONSTRAINT ck_variant_version CHECK (version >= 0)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Variant-level scannable codes, never reused, even when inactive. VARIANT codes are issued by this
-- service as EAN-13 in the store-internal range starting 21 (decision D6); VENDOR codes are entered.
-- The range starting 22 is reserved for roll, piece and lot labels issued by inventory-sales.
CREATE TABLE barcode (
    id            BINARY(16)   NOT NULL,
    code          VARCHAR(30)  CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    variant_id    BINARY(16)   NOT NULL,
    barcode_type  VARCHAR(10)  CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    is_active     BOOLEAN      NOT NULL,
    created_at    DATETIME(6)  NOT NULL,
    created_by    BINARY(16)   NOT NULL,
    updated_at    DATETIME(6)  NOT NULL,
    updated_by    BINARY(16)   NOT NULL,
    version       INT          NOT NULL,
    CONSTRAINT pk_barcode PRIMARY KEY (id),
    CONSTRAINT uk_barcode_code UNIQUE (code),
    CONSTRAINT fk_barcode_variant FOREIGN KEY (variant_id) REFERENCES variant (id) ON DELETE RESTRICT,
    CONSTRAINT ck_barcode_type CHECK (barcode_type IN ('VARIANT', 'VENDOR')),
    -- Issued codes are 13 digits starting 21. No entered code may fall in the 21 or 22 ranges.
    CONSTRAINT ck_barcode_range CHECK (
        (barcode_type = 'VARIANT') = (code REGEXP '^21[0-9]{11}$')
        AND NOT (barcode_type = 'VENDOR' AND code REGEXP '^2[12][0-9]{11}$')),
    CONSTRAINT ck_barcode_version CHECK (version >= 0),
    INDEX ix_barcode_variant (variant_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Next number for issued variant barcodes. One row per prefix, allocated with SELECT ... FOR UPDATE in the
-- same transaction as the barcode insert, so a rolled-back issue releases its number.
CREATE TABLE barcode_counter (
    prefix      CHAR(2)      CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    next_value  BIGINT       NOT NULL,
    updated_at  DATETIME(6)  NOT NULL,
    CONSTRAINT pk_barcode_counter PRIMARY KEY (prefix),
    -- Ten digits follow the prefix, then the check digit.
    CONSTRAINT ck_barcode_counter_next CHECK (next_value BETWEEN 1 AND 9999999999)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Product-specific conversions. Quantity in to_uom = quantity in from_uom x factor. Rows are never
-- updated: a change is a new row with a later effective_from.
CREATE TABLE uom_conversion (
    id              BINARY(16)     NOT NULL,
    product_id      BINARY(16)     NOT NULL,
    from_uom_id     BINARY(16)     NOT NULL,
    to_uom_id       BINARY(16)     NOT NULL,
    factor          DECIMAL(18,6)  NOT NULL,
    effective_from  DATE           NOT NULL,
    created_at      DATETIME(6)    NOT NULL,
    created_by      BINARY(16)     NOT NULL,
    updated_at      DATETIME(6)    NOT NULL,
    updated_by      BINARY(16)     NOT NULL,
    version         INT            NOT NULL,
    CONSTRAINT pk_uom_conversion PRIMARY KEY (id),
    CONSTRAINT uk_uom_conversion UNIQUE (product_id, from_uom_id, to_uom_id, effective_from),
    CONSTRAINT fk_uom_conversion_product FOREIGN KEY (product_id) REFERENCES product (id) ON DELETE RESTRICT,
    CONSTRAINT fk_uom_conversion_from FOREIGN KEY (from_uom_id) REFERENCES uom (id) ON DELETE RESTRICT,
    CONSTRAINT fk_uom_conversion_to FOREIGN KEY (to_uom_id) REFERENCES uom (id) ON DELETE RESTRICT,
    CONSTRAINT ck_uom_conversion_units CHECK (from_uom_id <> to_uom_id),
    CONSTRAINT ck_uom_conversion_factor CHECK (factor > 0),
    CONSTRAINT ck_uom_conversion_version CHECK (version >= 0),
    INDEX ix_uom_conversion_from (from_uom_id),
    INDEX ix_uom_conversion_to (to_uom_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Seed data (decision D5). Fixed ids so every environment agrees; the nil UUID marks the migration as the
-- author. MTR allows 3 decimals and PCS none (Phase 3); ROLL and BDL count whole rolls and bundles.
INSERT INTO uom (id, code, name, decimals_allowed, is_active, created_at, created_by, updated_at, updated_by, version) VALUES
    (UUID_TO_BIN('019ac9a0-0000-7000-8000-000000000001'), 'MTR',  'Metre',  3, TRUE, '2026-11-28 00:00:00.000000', UUID_TO_BIN('00000000-0000-0000-0000-000000000000'), '2026-11-28 00:00:00.000000', UUID_TO_BIN('00000000-0000-0000-0000-000000000000'), 0),
    (UUID_TO_BIN('019ac9a0-0000-7000-8000-000000000002'), 'PCS',  'Piece',  0, TRUE, '2026-11-28 00:00:00.000000', UUID_TO_BIN('00000000-0000-0000-0000-000000000000'), '2026-11-28 00:00:00.000000', UUID_TO_BIN('00000000-0000-0000-0000-000000000000'), 0),
    (UUID_TO_BIN('019ac9a0-0000-7000-8000-000000000003'), 'ROLL', 'Roll',   0, TRUE, '2026-11-28 00:00:00.000000', UUID_TO_BIN('00000000-0000-0000-0000-000000000000'), '2026-11-28 00:00:00.000000', UUID_TO_BIN('00000000-0000-0000-0000-000000000000'), 0),
    (UUID_TO_BIN('019ac9a0-0000-7000-8000-000000000004'), 'BDL',  'Bundle', 0, TRUE, '2026-11-28 00:00:00.000000', UUID_TO_BIN('00000000-0000-0000-0000-000000000000'), '2026-11-28 00:00:00.000000', UUID_TO_BIN('00000000-0000-0000-0000-000000000000'), 0);

INSERT INTO barcode_counter (prefix, next_value, updated_at) VALUES ('21', 1, '2026-11-28 00:00:00.000000');
