-- Finance and reporting (Phase 3 Revision 2, Sections 6.9 and 6.10; slices L12 and L13): vendor sub-ledger,
-- payables, vendor payments and their settlement, the sales register built from POS events, production
-- costs, neutral vouchers and their export batches. Everything here is built from events the other services
-- publish, except vendor payments, which are recorded here. Conventions as every service: UUIDv7
-- BINARY(16), UTC DATETIME(6), money DECIMAL(18,2).
-- [PENDING-P4] Ledger codes in vouchers are configurable placeholders until the accounting package is chosen.
-- [PENDING-P2] Tax amounts are carried as typed in purchasing; no tax is calculated here.

-- ------------------------------------------------------------------ read models (A7)

CREATE TABLE rm_vendor (
    id                  BINARY(16)    NOT NULL,
    code                VARCHAR(20)   CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    name                VARCHAR(200)  NOT NULL,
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
    site_location_id    BINARY(16)    NOT NULL,
    is_active           BOOLEAN       NOT NULL,
    source_version      INT           NOT NULL,
    updated_at          DATETIME(6)   NOT NULL,
    CONSTRAINT pk_rm_location PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- ------------------------------------------------------------------ payables

-- Posted vendor invoices (purchase.invoice.posted). settled_amount is what payments and debit notes cleared.
CREATE TABLE payable_invoice (
    id                BINARY(16)     NOT NULL,
    number            VARCHAR(50)    NOT NULL,
    vendor_id         BINARY(16)     NOT NULL,
    location_id       BINARY(16)     NOT NULL,
    vendor_invoice_no VARCHAR(50)    NOT NULL,
    invoice_date      DATE           NOT NULL,
    due_date          DATE           NOT NULL,
    taxable_amount    DECIMAL(18,2)  NOT NULL,
    tax_amount        DECIMAL(18,2)  NOT NULL,
    other_charges     DECIMAL(18,2)  NOT NULL,
    total             DECIMAL(18,2)  NOT NULL,
    settled_amount    DECIMAL(18,2)  NOT NULL,
    created_at        DATETIME(6)    NOT NULL,
    CONSTRAINT pk_payable_invoice PRIMARY KEY (id),
    CONSTRAINT ck_payable_invoice_settled CHECK (settled_amount >= 0 AND settled_amount <= total),
    INDEX ix_payable_invoice_vendor (vendor_id, due_date),
    INDEX ix_payable_invoice_date (invoice_date)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Debit notes (purchase.debit-note.posted). unallocated_amount is the part not yet set against an invoice.
CREATE TABLE payable_debit_note (
    id                  BINARY(16)     NOT NULL,
    number              VARCHAR(50)    NOT NULL,
    vendor_id           BINARY(16)     NOT NULL,
    location_id         BINARY(16)     NOT NULL,
    note_date           DATE           NOT NULL,
    reason_code         VARCHAR(30)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    invoice_id          BINARY(16)     NULL,
    amount              DECIMAL(18,2)  NOT NULL,
    tax_amount          DECIMAL(18,2)  NOT NULL,
    total               DECIMAL(18,2)  NOT NULL,
    unallocated_amount  DECIMAL(18,2)  NOT NULL,
    created_at          DATETIME(6)    NOT NULL,
    CONSTRAINT pk_payable_debit_note PRIMARY KEY (id),
    CONSTRAINT ck_payable_debit_note_unallocated CHECK (unallocated_amount >= 0 AND unallocated_amount <= total),
    INDEX ix_payable_debit_note_vendor (vendor_id, note_date)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE vendor_payment (
    id                  BINARY(16)     NOT NULL,
    number              VARCHAR(50)    NOT NULL,
    vendor_id           BINARY(16)     NOT NULL,
    location_id         BINARY(16)     NOT NULL,
    payment_date        DATE           NOT NULL,
    method_code         VARCHAR(20)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    reference           VARCHAR(60)    NULL,
    amount              DECIMAL(18,2)  NOT NULL,
    unallocated_amount  DECIMAL(18,2)  NOT NULL,
    status              VARCHAR(20)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    remarks             VARCHAR(500)   NULL,
    cancel_reason       VARCHAR(500)   NULL,
    created_at          DATETIME(6)    NOT NULL,
    created_by          BINARY(16)     NOT NULL,
    updated_at          DATETIME(6)    NOT NULL,
    updated_by          BINARY(16)     NOT NULL,
    version             INT            NOT NULL,
    CONSTRAINT pk_vendor_payment PRIMARY KEY (id),
    CONSTRAINT uk_vendor_payment_number UNIQUE (number),
    CONSTRAINT ck_vendor_payment_method CHECK (method_code IN ('CASH', 'BANK_TRANSFER', 'CHEQUE', 'UPI')),
    CONSTRAINT ck_vendor_payment_status CHECK (status IN ('POSTED', 'CANCELLED')),
    CONSTRAINT ck_vendor_payment_amounts CHECK (amount > 0 AND unallocated_amount >= 0 AND unallocated_amount <= amount),
    INDEX ix_vendor_payment_vendor (vendor_id, payment_date),
    INDEX ix_vendor_payment_date (payment_date)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- What cleared each invoice: a payment or a debit note. Rows of a cancelled payment are deleted.
CREATE TABLE vendor_settlement (
    id           BINARY(16)     NOT NULL,
    invoice_id   BINARY(16)     NOT NULL,
    source_type  VARCHAR(20)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    source_id    BINARY(16)     NOT NULL,
    amount       DECIMAL(18,2)  NOT NULL,
    created_at   DATETIME(6)    NOT NULL,
    CONSTRAINT pk_vendor_settlement PRIMARY KEY (id),
    CONSTRAINT fk_vendor_settlement_invoice FOREIGN KEY (invoice_id) REFERENCES payable_invoice (id) ON DELETE RESTRICT,
    CONSTRAINT ck_vendor_settlement_source CHECK (source_type IN ('PAYMENT', 'DEBIT_NOTE')),
    CONSTRAINT ck_vendor_settlement_amount CHECK (amount > 0),
    INDEX ix_vendor_settlement_invoice (invoice_id),
    INDEX ix_vendor_settlement_source (source_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Vendor sub-ledger. credit raises what is owed (invoice); debit lowers it (debit note, payment). Append only.
CREATE TABLE vendor_ledger_entry (
    id               BINARY(16)     NOT NULL,
    vendor_id        BINARY(16)     NOT NULL,
    location_id      BINARY(16)     NOT NULL,
    entry_date       DATE           NOT NULL,
    due_date         DATE           NULL,
    entry_type       VARCHAR(20)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    source_id        BINARY(16)     NOT NULL,
    document_number  VARCHAR(50)    NOT NULL,
    reference        VARCHAR(60)    NULL,
    debit            DECIMAL(18,2)  NOT NULL,
    credit           DECIMAL(18,2)  NOT NULL,
    created_at       DATETIME(6)    NOT NULL,
    CONSTRAINT pk_vendor_ledger_entry PRIMARY KEY (id),
    CONSTRAINT uk_vendor_ledger_entry_source UNIQUE (entry_type, source_id),
    CONSTRAINT ck_vendor_ledger_entry_type CHECK (entry_type IN ('INVOICE', 'DEBIT_NOTE', 'PAYMENT', 'PAYMENT_REVERSAL')),
    CONSTRAINT ck_vendor_ledger_entry_amounts CHECK (debit >= 0 AND credit >= 0 AND (debit = 0) <> (credit = 0)),
    INDEX ix_vendor_ledger_entry_vendor (vendor_id, entry_date, id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- ------------------------------------------------------------------ sales register

-- One row per bill, bill cancellation and sales return. Amounts are signed: cancellations and returns are negative.
CREATE TABLE sales_register (
    id               BINARY(16)     NOT NULL,
    doc_type         VARCHAR(20)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    source_id        BINARY(16)     NOT NULL,
    bill_id          BINARY(16)     NULL,
    number           VARCHAR(50)    NOT NULL,
    location_id      BINARY(16)     NOT NULL,
    business_date    DATE           NOT NULL,
    customer_id      BINARY(16)     NULL,
    gross_amount     DECIMAL(18,2)  NOT NULL,
    discount_amount  DECIMAL(18,2)  NOT NULL,
    round_off        DECIMAL(18,2)  NOT NULL,
    net_amount       DECIMAL(18,2)  NOT NULL,
    cost_value       DECIMAL(18,2)  NOT NULL,
    refund_mode      VARCHAR(20)    CHARACTER SET ascii COLLATE ascii_bin NULL,
    created_at       DATETIME(6)    NOT NULL,
    CONSTRAINT pk_sales_register PRIMARY KEY (id),
    CONSTRAINT uk_sales_register_source UNIQUE (doc_type, source_id),
    CONSTRAINT ck_sales_register_type CHECK (doc_type IN ('BILL', 'BILL_CANCEL', 'SALES_RETURN')),
    INDEX ix_sales_register_day (business_date, location_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Money taken or paid back by payment method. Cash is net of change. Signed like the register.
CREATE TABLE sales_receipt (
    id             BINARY(16)     NOT NULL,
    register_id    BINARY(16)     NOT NULL,
    line_no        SMALLINT       NOT NULL,
    location_id    BINARY(16)     NOT NULL,
    business_date  DATE           NOT NULL,
    method_code    VARCHAR(20)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    reference      VARCHAR(60)    NULL,
    amount         DECIMAL(18,2)  NOT NULL,
    CONSTRAINT pk_sales_receipt PRIMARY KEY (id),
    CONSTRAINT uk_sales_receipt_line UNIQUE (register_id, line_no),
    CONSTRAINT fk_sales_receipt_register FOREIGN KEY (register_id) REFERENCES sales_register (id) ON DELETE RESTRICT,
    INDEX ix_sales_receipt_day (business_date, location_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Closed POS days (sales.day.closed), the cashier's figures as closed.
CREATE TABLE sales_day_close (
    location_id     BINARY(16)     NOT NULL,
    business_date   DATE           NOT NULL,
    bill_count      INT            NOT NULL,
    net_sales       DECIMAL(18,2)  NOT NULL,
    returns_amount  DECIMAL(18,2)  NOT NULL,
    cash_in_hand    DECIMAL(18,2)  NOT NULL,
    summary         JSON           NOT NULL,
    closed_at       DATETIME(6)    NOT NULL,
    CONSTRAINT pk_sales_day_close PRIMARY KEY (location_id, business_date)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- ------------------------------------------------------------------ production costs

CREATE TABLE production_register (
    id                BINARY(16)     NOT NULL,
    number            VARCHAR(50)    NOT NULL,
    location_id       BINARY(16)     NOT NULL,
    business_date     DATE           NOT NULL,
    output_variant_id BINARY(16)     NOT NULL,
    quantity          DECIMAL(18,3)  NOT NULL,
    material_cost     DECIMAL(18,2)  NOT NULL,
    labour_cost       DECIMAL(18,2)  NOT NULL,
    unit_cost         DECIMAL(18,4)  NOT NULL,
    created_at        DATETIME(6)    NOT NULL,
    CONSTRAINT pk_production_register PRIMARY KEY (id),
    INDEX ix_production_register_day (business_date, location_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- ------------------------------------------------------------------ neutral vouchers and export

CREATE TABLE voucher_export_batch (
    id             BINARY(16)     NOT NULL,
    number         VARCHAR(50)    NOT NULL,
    from_date      DATE           NOT NULL,
    to_date        DATE           NOT NULL,
    location_id    BINARY(16)     NULL,
    voucher_count  INT            NOT NULL,
    total_amount   DECIMAL(18,2)  NOT NULL,
    created_at     DATETIME(6)    NOT NULL,
    created_by     BINARY(16)     NOT NULL,
    CONSTRAINT pk_voucher_export_batch PRIMARY KEY (id),
    CONSTRAINT uk_voucher_export_batch_number UNIQUE (number)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- One balanced double-entry voucher per business document. Exported once, then locked to its batch.
CREATE TABLE voucher (
    id               BINARY(16)     NOT NULL,
    voucher_type     VARCHAR(20)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    voucher_date     DATE           NOT NULL,
    location_id      BINARY(16)     NOT NULL,
    source_id        BINARY(16)     NOT NULL,
    source_number    VARCHAR(50)    NOT NULL,
    party_code       VARCHAR(20)    NULL,
    narration        VARCHAR(300)   NOT NULL,
    amount           DECIMAL(18,2)  NOT NULL,
    export_batch_id  BINARY(16)     NULL,
    created_at       DATETIME(6)    NOT NULL,
    CONSTRAINT pk_voucher PRIMARY KEY (id),
    CONSTRAINT uk_voucher_source UNIQUE (voucher_type, source_id),
    CONSTRAINT fk_voucher_batch FOREIGN KEY (export_batch_id) REFERENCES voucher_export_batch (id) ON DELETE RESTRICT,
    CONSTRAINT ck_voucher_type CHECK (voucher_type IN ('PURCHASE', 'DEBIT_NOTE', 'PAYMENT', 'PAYMENT_REVERSAL', 'SALES', 'SALES_CANCEL',
        'SALES_RETURN')),
    INDEX ix_voucher_date (voucher_date, location_id),
    INDEX ix_voucher_batch (export_batch_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE voucher_line (
    voucher_id   BINARY(16)     NOT NULL,
    line_no      SMALLINT       NOT NULL,
    ledger_code  VARCHAR(40)    NOT NULL,
    party_code   VARCHAR(20)    NULL,
    debit        DECIMAL(18,2)  NOT NULL,
    credit       DECIMAL(18,2)  NOT NULL,
    CONSTRAINT pk_voucher_line PRIMARY KEY (voucher_id, line_no),
    CONSTRAINT fk_voucher_line_voucher FOREIGN KEY (voucher_id) REFERENCES voucher (id) ON DELETE RESTRICT,
    CONSTRAINT ck_voucher_line_amounts CHECK (debit >= 0 AND credit >= 0 AND (debit = 0) <> (credit = 0))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
