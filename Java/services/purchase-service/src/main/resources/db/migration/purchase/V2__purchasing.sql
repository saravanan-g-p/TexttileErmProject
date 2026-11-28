-- Purchasing (Phase 3 Revision 2, Section 6; slices L6 to L8): purchase orders, goods receipts with QC and
-- landed cost, purchase returns, vendor invoices with three-way match, debit notes and cost adjustment
-- requests. Conventions as every service: UUIDv7 BINARY(16), UTC DATETIME(6), money DECIMAL(18,2),
-- quantities DECIMAL(18,3) in the product's stock unit, unit prices DECIMAL(18,4).
-- [PENDING-P2] Tax amounts are typed from the vendor's invoice; no tax is calculated here.

-- ------------------------------------------------------------------ read models (A7)

CREATE TABLE rm_vendor (
    id                  BINARY(16)    NOT NULL,
    code                VARCHAR(20)   CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    name                VARCHAR(200)  NOT NULL,
    state_code          CHAR(2)       CHARACTER SET ascii COLLATE ascii_bin NULL,
    gstin               VARCHAR(15)   CHARACTER SET ascii COLLATE ascii_bin NULL,
    payment_terms_days  SMALLINT      NOT NULL,
    is_active           BOOLEAN       NOT NULL,
    source_version      INT           NOT NULL,
    updated_at          DATETIME(6)   NOT NULL,
    CONSTRAINT pk_rm_vendor PRIMARY KEY (id),
    INDEX ix_rm_vendor_code (code)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE rm_location (
    id                  BINARY(16)    NOT NULL,
    code                VARCHAR(32)   CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    name                VARCHAR(120)  NOT NULL,
    location_type       VARCHAR(30)   CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    parent_location_id  BINARY(16)    NULL,
    site_location_id    BINARY(16)    NOT NULL,
    is_stock_holding    BOOLEAN       NOT NULL,
    is_active           BOOLEAN       NOT NULL,
    source_version      INT           NOT NULL,
    updated_at          DATETIME(6)   NOT NULL,
    CONSTRAINT pk_rm_location PRIMARY KEY (id)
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
    tracking_mode     VARCHAR(10)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    stock_uom         VARCHAR(10)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    is_purchasable    BOOLEAN        NOT NULL,
    product_active    BOOLEAN        NOT NULL,
    product_version   INT            NOT NULL,
    updated_at        DATETIME(6)    NOT NULL,
    CONSTRAINT pk_rm_variant PRIMARY KEY (id),
    INDEX ix_rm_variant_sku (sku),
    INDEX ix_rm_variant_name (product_name)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- ------------------------------------------------------------------ purchase orders

CREATE TABLE purchase_order (
    id              BINARY(16)     NOT NULL,
    number          VARCHAR(50)    NULL,
    vendor_id       BINARY(16)     NOT NULL,
    location_id     BINARY(16)     NOT NULL,
    order_date      DATE           NOT NULL,
    expected_date   DATE           NULL,
    status          VARCHAR(20)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    remarks         VARCHAR(500)   NULL,
    total_value     DECIMAL(18,2)  NOT NULL,
    submitted_by    BINARY(16)     NULL,
    submitted_at    DATETIME(6)    NULL,
    approved_by     BINARY(16)     NULL,
    approved_at     DATETIME(6)    NULL,
    closed_reason   VARCHAR(500)   NULL,
    created_at      DATETIME(6)    NOT NULL,
    created_by      BINARY(16)     NOT NULL,
    updated_at      DATETIME(6)    NOT NULL,
    updated_by      BINARY(16)     NOT NULL,
    version         INT            NOT NULL,
    CONSTRAINT pk_purchase_order PRIMARY KEY (id),
    CONSTRAINT uk_purchase_order_number UNIQUE (number),
    CONSTRAINT ck_purchase_order_status CHECK (status IN ('DRAFT', 'SUBMITTED', 'APPROVED', 'PARTIALLY_RECEIVED', 'RECEIVED',
        'CLOSED', 'CANCELLED')),
    INDEX ix_purchase_order_vendor (vendor_id, status),
    INDEX ix_purchase_order_location (location_id, status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE purchase_order_line (
    id                 BINARY(16)     NOT NULL,
    order_id           BINARY(16)     NOT NULL,
    line_no            SMALLINT       NOT NULL,
    variant_id         BINARY(16)     NOT NULL,
    quantity           DECIMAL(18,3)  NOT NULL,
    unit_price         DECIMAL(18,4)  NOT NULL,
    received_quantity  DECIMAL(18,3)  NOT NULL,
    CONSTRAINT pk_purchase_order_line PRIMARY KEY (id),
    CONSTRAINT uk_purchase_order_line UNIQUE (order_id, line_no),
    CONSTRAINT fk_purchase_order_line_order FOREIGN KEY (order_id) REFERENCES purchase_order (id) ON DELETE CASCADE,
    CONSTRAINT ck_purchase_order_line_quantity CHECK (quantity > 0 AND received_quantity >= 0 AND unit_price >= 0)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- ------------------------------------------------------------------ goods receipts and QC

-- A GRN is a draft until QC is recorded and it is posted. Accepted quantity goes to the site; rejected
-- quantity goes to the site's QUARANTINE location to wait for a purchase return (H8). Freight and other
-- charges are spread over the accepted value as landed cost ([PROVISIONAL] allocation by value).
CREATE TABLE grn (
    id                   BINARY(16)     NOT NULL,
    number               VARCHAR(50)    NULL,
    order_id             BINARY(16)     NULL,
    vendor_id            BINARY(16)     NOT NULL,
    location_id          BINARY(16)     NOT NULL,
    vendor_document_no   VARCHAR(50)    NULL,
    vendor_document_date DATE           NULL,
    received_date        DATE           NOT NULL,
    freight              DECIMAL(18,2)  NOT NULL,
    other_charges        DECIMAL(18,2)  NOT NULL,
    status               VARCHAR(20)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    qc_status            VARCHAR(20)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    qc_by                BINARY(16)     NULL,
    qc_at                DATETIME(6)    NULL,
    remarks              VARCHAR(500)   NULL,
    posted_by            BINARY(16)     NULL,
    posted_at            DATETIME(6)    NULL,
    created_at           DATETIME(6)    NOT NULL,
    created_by           BINARY(16)     NOT NULL,
    updated_at           DATETIME(6)    NOT NULL,
    updated_by           BINARY(16)     NOT NULL,
    version              INT            NOT NULL,
    CONSTRAINT pk_grn PRIMARY KEY (id),
    CONSTRAINT uk_grn_number UNIQUE (number),
    CONSTRAINT fk_grn_order FOREIGN KEY (order_id) REFERENCES purchase_order (id) ON DELETE RESTRICT,
    CONSTRAINT ck_grn_status CHECK (status IN ('DRAFT', 'POSTED', 'CANCELLED')),
    CONSTRAINT ck_grn_qc_status CHECK (qc_status IN ('PENDING', 'RECORDED')),
    CONSTRAINT ck_grn_charges CHECK (freight >= 0 AND other_charges >= 0),
    INDEX ix_grn_vendor (vendor_id, status),
    INDEX ix_grn_location (location_id, received_date)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE grn_line (
    id                 BINARY(16)     NOT NULL,
    grn_id             BINARY(16)     NOT NULL,
    line_no            SMALLINT       NOT NULL,
    order_line_id      BINARY(16)     NULL,
    variant_id         BINARY(16)     NOT NULL,
    received_quantity  DECIMAL(18,3)  NOT NULL,
    accepted_quantity  DECIMAL(18,3)  NOT NULL,
    rejected_quantity  DECIMAL(18,3)  NOT NULL,
    rejection_reason   VARCHAR(200)   NULL,
    unit_price         DECIMAL(18,4)  NOT NULL,
    landed_unit_cost   DECIMAL(18,4)  NULL,
    returned_quantity  DECIMAL(18,3)  NOT NULL,
    invoiced_quantity  DECIMAL(18,3)  NOT NULL,
    CONSTRAINT pk_grn_line PRIMARY KEY (id),
    CONSTRAINT uk_grn_line UNIQUE (grn_id, line_no),
    CONSTRAINT fk_grn_line_grn FOREIGN KEY (grn_id) REFERENCES grn (id) ON DELETE CASCADE,
    CONSTRAINT fk_grn_line_order_line FOREIGN KEY (order_line_id) REFERENCES purchase_order_line (id) ON DELETE RESTRICT,
    CONSTRAINT ck_grn_line_quantities CHECK (received_quantity > 0 AND accepted_quantity >= 0 AND rejected_quantity >= 0
        AND accepted_quantity + rejected_quantity = received_quantity AND returned_quantity >= 0
        AND returned_quantity <= rejected_quantity AND invoiced_quantity >= 0 AND unit_price >= 0)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Rolls, pieces and lots of a tracked line, one row each, with its own QC result. Inventory creates a
-- stock unit (and label) per row when the GRN is posted and keeps this id as its source reference.
CREATE TABLE grn_line_unit (
    id            BINARY(16)     NOT NULL,
    grn_line_id   BINARY(16)     NOT NULL,
    seq           SMALLINT       NOT NULL,
    quantity      DECIMAL(18,3)  NOT NULL,
    lot_number    VARCHAR(40)    NULL,
    accepted      BOOLEAN        NOT NULL,
    returned      BOOLEAN        NOT NULL,
    CONSTRAINT pk_grn_line_unit PRIMARY KEY (id),
    CONSTRAINT uk_grn_line_unit UNIQUE (grn_line_id, seq),
    CONSTRAINT fk_grn_line_unit_line FOREIGN KEY (grn_line_id) REFERENCES grn_line (id) ON DELETE CASCADE,
    CONSTRAINT ck_grn_line_unit_quantity CHECK (quantity > 0)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- ------------------------------------------------------------------ purchase returns and debit notes

-- R1 returns QC-rejected goods from QUARANTINE only. Accepted goods found faulty later are written off with
-- a stock adjustment and claimed with a manual debit note.
CREATE TABLE purchase_return (
    id            BINARY(16)     NOT NULL,
    number        VARCHAR(50)    NOT NULL,
    grn_id        BINARY(16)     NOT NULL,
    vendor_id     BINARY(16)     NOT NULL,
    location_id   BINARY(16)     NOT NULL,
    return_date   DATE           NOT NULL,
    reason        VARCHAR(200)   NOT NULL,
    total_value   DECIMAL(18,2)  NOT NULL,
    created_at    DATETIME(6)    NOT NULL,
    created_by    BINARY(16)     NOT NULL,
    CONSTRAINT pk_purchase_return PRIMARY KEY (id),
    CONSTRAINT uk_purchase_return_number UNIQUE (number),
    CONSTRAINT fk_purchase_return_grn FOREIGN KEY (grn_id) REFERENCES grn (id) ON DELETE RESTRICT,
    INDEX ix_purchase_return_vendor (vendor_id, return_date)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE purchase_return_line (
    id             BINARY(16)     NOT NULL,
    return_id      BINARY(16)     NOT NULL,
    line_no        SMALLINT       NOT NULL,
    grn_line_id    BINARY(16)     NOT NULL,
    grn_unit_id    BINARY(16)     NULL,
    variant_id     BINARY(16)     NOT NULL,
    quantity       DECIMAL(18,3)  NOT NULL,
    unit_price     DECIMAL(18,4)  NOT NULL,
    CONSTRAINT pk_purchase_return_line PRIMARY KEY (id),
    CONSTRAINT uk_purchase_return_line UNIQUE (return_id, line_no),
    CONSTRAINT fk_purchase_return_line_return FOREIGN KEY (return_id) REFERENCES purchase_return (id) ON DELETE CASCADE,
    CONSTRAINT fk_purchase_return_line_grn_line FOREIGN KEY (grn_line_id) REFERENCES grn_line (id) ON DELETE RESTRICT,
    CONSTRAINT ck_purchase_return_line_quantity CHECK (quantity > 0)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- A claim on the vendor that reduces what is owed: from a purchase return, or typed by hand for a price
-- difference, a shortage or faulty goods. [PENDING-P2] tax_amount is typed, never calculated.
CREATE TABLE debit_note (
    id                  BINARY(16)     NOT NULL,
    number              VARCHAR(50)    NOT NULL,
    vendor_id           BINARY(16)     NOT NULL,
    location_id         BINARY(16)     NOT NULL,
    note_date           DATE           NOT NULL,
    purchase_return_id  BINARY(16)     NULL,
    invoice_id          BINARY(16)     NULL,
    reason_code         VARCHAR(30)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    remarks             VARCHAR(500)   NULL,
    amount              DECIMAL(18,2)  NOT NULL,
    tax_amount          DECIMAL(18,2)  NOT NULL,
    total               DECIMAL(18,2)  NOT NULL,
    created_at          DATETIME(6)    NOT NULL,
    created_by          BINARY(16)     NOT NULL,
    CONSTRAINT pk_debit_note PRIMARY KEY (id),
    CONSTRAINT uk_debit_note_number UNIQUE (number),
    CONSTRAINT uk_debit_note_return UNIQUE (purchase_return_id),
    CONSTRAINT fk_debit_note_return FOREIGN KEY (purchase_return_id) REFERENCES purchase_return (id) ON DELETE RESTRICT,
    CONSTRAINT ck_debit_note_reason CHECK (reason_code IN ('PURCHASE_RETURN', 'PRICE_DIFFERENCE', 'SHORTAGE', 'DAMAGED_GOODS', 'OTHER')),
    CONSTRAINT ck_debit_note_amounts CHECK (amount >= 0 AND tax_amount >= 0 AND total = amount + tax_amount AND total > 0),
    INDEX ix_debit_note_vendor (vendor_id, note_date)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- ------------------------------------------------------------------ vendor invoices and three-way match

CREATE TABLE vendor_invoice (
    id                 BINARY(16)     NOT NULL,
    number             VARCHAR(50)    NULL,
    vendor_id          BINARY(16)     NOT NULL,
    location_id        BINARY(16)     NOT NULL,
    vendor_invoice_no  VARCHAR(50)    NOT NULL,
    invoice_date       DATE           NOT NULL,
    due_date           DATE           NOT NULL,
    taxable_amount     DECIMAL(18,2)  NOT NULL,
    tax_amount         DECIMAL(18,2)  NOT NULL,
    other_charges      DECIMAL(18,2)  NOT NULL,
    total              DECIMAL(18,2)  NOT NULL,
    status             VARCHAR(20)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    match_status       VARCHAR(20)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    match_notes        VARCHAR(2000)  NULL,
    override_reason    VARCHAR(500)   NULL,
    posted_by          BINARY(16)     NULL,
    posted_at          DATETIME(6)    NULL,
    created_at         DATETIME(6)    NOT NULL,
    created_by         BINARY(16)     NOT NULL,
    updated_at         DATETIME(6)    NOT NULL,
    updated_by         BINARY(16)     NOT NULL,
    version            INT            NOT NULL,
    CONSTRAINT pk_vendor_invoice PRIMARY KEY (id),
    CONSTRAINT uk_vendor_invoice_number UNIQUE (number),
    CONSTRAINT uk_vendor_invoice_vendor_no UNIQUE (vendor_id, vendor_invoice_no),
    CONSTRAINT ck_vendor_invoice_status CHECK (status IN ('DRAFT', 'POSTED', 'CANCELLED')),
    CONSTRAINT ck_vendor_invoice_match CHECK (match_status IN ('MATCHED', 'MISMATCH')),
    CONSTRAINT ck_vendor_invoice_amounts CHECK (taxable_amount >= 0 AND tax_amount >= 0 AND other_charges >= 0
        AND total = taxable_amount + tax_amount + other_charges),
    INDEX ix_vendor_invoice_vendor (vendor_id, status, due_date)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE vendor_invoice_line (
    id              BINARY(16)     NOT NULL,
    invoice_id      BINARY(16)     NOT NULL,
    line_no         SMALLINT       NOT NULL,
    grn_line_id     BINARY(16)     NOT NULL,
    variant_id      BINARY(16)     NOT NULL,
    quantity        DECIMAL(18,3)  NOT NULL,
    unit_price      DECIMAL(18,4)  NOT NULL,
    amount          DECIMAL(18,2)  NOT NULL,
    order_price     DECIMAL(18,4)  NULL,
    grn_price       DECIMAL(18,4)  NOT NULL,
    match_result    VARCHAR(30)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    CONSTRAINT pk_vendor_invoice_line PRIMARY KEY (id),
    CONSTRAINT uk_vendor_invoice_line UNIQUE (invoice_id, line_no),
    CONSTRAINT fk_vendor_invoice_line_invoice FOREIGN KEY (invoice_id) REFERENCES vendor_invoice (id) ON DELETE CASCADE,
    CONSTRAINT fk_vendor_invoice_line_grn_line FOREIGN KEY (grn_line_id) REFERENCES grn_line (id) ON DELETE RESTRICT,
    CONSTRAINT ck_vendor_invoice_line CHECK (quantity > 0 AND unit_price >= 0)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- C2: an invoice price that differs from the price stock was received at. Recorded for review; stock is
-- not revalued in R1.
CREATE TABLE cost_adjustment_request (
    id              BINARY(16)     NOT NULL,
    invoice_id      BINARY(16)     NOT NULL,
    grn_line_id     BINARY(16)     NOT NULL,
    variant_id      BINARY(16)     NOT NULL,
    quantity        DECIMAL(18,3)  NOT NULL,
    received_price  DECIMAL(18,4)  NOT NULL,
    invoiced_price  DECIMAL(18,4)  NOT NULL,
    difference      DECIMAL(18,2)  NOT NULL,
    status          VARCHAR(20)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    created_at      DATETIME(6)    NOT NULL,
    created_by      BINARY(16)     NOT NULL,
    CONSTRAINT pk_cost_adjustment_request PRIMARY KEY (id),
    CONSTRAINT ck_cost_adjustment_request_status CHECK (status IN ('OPEN', 'ACCEPTED', 'DISMISSED')),
    INDEX ix_cost_adjustment_request_status (status, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
