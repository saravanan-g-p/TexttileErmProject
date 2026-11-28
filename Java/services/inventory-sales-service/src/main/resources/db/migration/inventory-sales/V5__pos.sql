-- Walk-in POS (Phase 3 Revision 2, Section 7; slice L10): customers, bills with payments, sales returns,
-- credit notes and day close. Online-only POS (provisional): a bill is final when the server commits it.
-- [PENDING-P2] Prices are tax-inclusive and no tax is split out on a bill.

CREATE TABLE customer (
    id           BINARY(16)    NOT NULL,
    phone        VARCHAR(15)   CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    name         VARCHAR(120)  NOT NULL,
    email        VARCHAR(254)  NULL,
    city         VARCHAR(80)   NULL,
    notes        VARCHAR(500)  NULL,
    is_active    BOOLEAN       NOT NULL,
    created_at   DATETIME(6)   NOT NULL,
    created_by   BINARY(16)    NOT NULL,
    updated_at   DATETIME(6)   NOT NULL,
    updated_by   BINARY(16)    NOT NULL,
    version      INT           NOT NULL,
    CONSTRAINT pk_customer PRIMARY KEY (id),
    CONSTRAINT uk_customer_phone UNIQUE (phone),
    CONSTRAINT ck_customer_phone CHECK (phone REGEXP '^[0-9]{10,15}$'),
    INDEX ix_customer_name (name)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- One row per site and business date once anything is billed; CLOSED stops further bills and returns.
CREATE TABLE pos_day (
    location_id     BINARY(16)     NOT NULL,
    business_date   DATE           NOT NULL,
    status          VARCHAR(10)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    opened_at       DATETIME(6)    NOT NULL,
    closed_by       BINARY(16)     NULL,
    closed_at       DATETIME(6)    NULL,
    summary         JSON           NULL,
    CONSTRAINT pk_pos_day PRIMARY KEY (location_id, business_date),
    CONSTRAINT ck_pos_day_status CHECK (status IN ('OPEN', 'CLOSED'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE bill (
    id               BINARY(16)     NOT NULL,
    number           VARCHAR(50)    NOT NULL,
    location_id      BINARY(16)     NOT NULL,
    business_date    DATE           NOT NULL,
    customer_id      BINARY(16)     NULL,
    status           VARCHAR(20)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    gross_amount     DECIMAL(18,2)  NOT NULL,
    discount_amount  DECIMAL(18,2)  NOT NULL,
    round_off        DECIMAL(18,2)  NOT NULL,
    total            DECIMAL(18,2)  NOT NULL,
    cost_value       DECIMAL(18,2)  NOT NULL,
    change_given     DECIMAL(18,2)  NOT NULL,
    override_by      BINARY(16)     NULL,
    override_reason  VARCHAR(200)   NULL,
    cancelled_by     BINARY(16)     NULL,
    cancelled_at     DATETIME(6)    NULL,
    cancel_reason    VARCHAR(200)   NULL,
    created_at       DATETIME(6)    NOT NULL,
    created_by       BINARY(16)     NOT NULL,
    version          INT            NOT NULL,
    CONSTRAINT pk_bill PRIMARY KEY (id),
    CONSTRAINT uk_bill_number UNIQUE (number),
    CONSTRAINT fk_bill_customer FOREIGN KEY (customer_id) REFERENCES customer (id) ON DELETE RESTRICT,
    CONSTRAINT ck_bill_status CHECK (status IN ('FINALIZED', 'CANCELLED')),
    CONSTRAINT ck_bill_amounts CHECK (gross_amount >= 0 AND discount_amount >= 0 AND total >= 0 AND change_given >= 0),
    INDEX ix_bill_day (location_id, business_date),
    INDEX ix_bill_customer (customer_id, business_date)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE bill_line (
    id                 BINARY(16)     NOT NULL,
    bill_id            BINARY(16)     NOT NULL,
    line_no            SMALLINT       NOT NULL,
    variant_id         BINARY(16)     NOT NULL,
    stock_unit_id      BINARY(16)     NULL,
    quantity           DECIMAL(18,3)  NOT NULL,
    mrp                DECIMAL(18,2)  NULL,
    list_price         DECIMAL(18,2)  NULL,
    unit_price         DECIMAL(18,2)  NOT NULL,
    discount_amount    DECIMAL(18,2)  NOT NULL,
    net_amount         DECIMAL(18,2)  NOT NULL,
    unit_cost          DECIMAL(18,4)  NOT NULL,
    returned_quantity  DECIMAL(18,3)  NOT NULL,
    CONSTRAINT pk_bill_line PRIMARY KEY (id),
    CONSTRAINT uk_bill_line UNIQUE (bill_id, line_no),
    CONSTRAINT fk_bill_line_bill FOREIGN KEY (bill_id) REFERENCES bill (id) ON DELETE RESTRICT,
    CONSTRAINT ck_bill_line CHECK (quantity > 0 AND unit_price >= 0 AND discount_amount >= 0 AND net_amount >= 0
        AND returned_quantity >= 0 AND returned_quantity <= quantity)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE bill_payment (
    id                 BINARY(16)     NOT NULL,
    bill_id            BINARY(16)     NOT NULL,
    payment_method_id  BINARY(16)     NOT NULL,
    method_code        VARCHAR(20)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    amount             DECIMAL(18,2)  NOT NULL,
    reference          VARCHAR(60)    NULL,
    CONSTRAINT pk_bill_payment PRIMARY KEY (id),
    CONSTRAINT fk_bill_payment_bill FOREIGN KEY (bill_id) REFERENCES bill (id) ON DELETE RESTRICT,
    CONSTRAINT ck_bill_payment_amount CHECK (amount > 0),
    INDEX ix_bill_payment_bill (bill_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE sales_return (
    id              BINARY(16)     NOT NULL,
    number          VARCHAR(50)    NOT NULL,
    bill_id         BINARY(16)     NOT NULL,
    location_id     BINARY(16)     NOT NULL,
    business_date   DATE           NOT NULL,
    reason          VARCHAR(200)   NOT NULL,
    refund_mode     VARCHAR(20)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    amount          DECIMAL(18,2)  NOT NULL,
    created_at      DATETIME(6)    NOT NULL,
    created_by      BINARY(16)     NOT NULL,
    CONSTRAINT pk_sales_return PRIMARY KEY (id),
    CONSTRAINT uk_sales_return_number UNIQUE (number),
    CONSTRAINT fk_sales_return_bill FOREIGN KEY (bill_id) REFERENCES bill (id) ON DELETE RESTRICT,
    CONSTRAINT ck_sales_return_refund CHECK (refund_mode IN ('CASH', 'CREDIT_NOTE')),
    INDEX ix_sales_return_day (location_id, business_date)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE sales_return_line (
    id            BINARY(16)     NOT NULL,
    return_id     BINARY(16)     NOT NULL,
    bill_line_id  BINARY(16)     NOT NULL,
    quantity      DECIMAL(18,3)  NOT NULL,
    amount        DECIMAL(18,2)  NOT NULL,
    CONSTRAINT pk_sales_return_line PRIMARY KEY (id),
    CONSTRAINT fk_sales_return_line_return FOREIGN KEY (return_id) REFERENCES sales_return (id) ON DELETE RESTRICT,
    CONSTRAINT fk_sales_return_line_bill_line FOREIGN KEY (bill_line_id) REFERENCES bill_line (id) ON DELETE RESTRICT,
    CONSTRAINT ck_sales_return_line CHECK (quantity > 0 AND amount >= 0)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Store credit from a return, spent as the CREDIT_NOTE payment method with the note number as reference.
CREATE TABLE credit_note (
    id              BINARY(16)     NOT NULL,
    number          VARCHAR(50)    NOT NULL,
    location_id     BINARY(16)     NOT NULL,
    customer_id     BINARY(16)     NULL,
    sales_return_id BINARY(16)     NOT NULL,
    issue_date      DATE           NOT NULL,
    amount          DECIMAL(18,2)  NOT NULL,
    balance         DECIMAL(18,2)  NOT NULL,
    status          VARCHAR(20)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    created_at      DATETIME(6)    NOT NULL,
    created_by      BINARY(16)     NOT NULL,
    updated_at      DATETIME(6)    NOT NULL,
    CONSTRAINT pk_credit_note PRIMARY KEY (id),
    CONSTRAINT uk_credit_note_number UNIQUE (number),
    CONSTRAINT uk_credit_note_return UNIQUE (sales_return_id),
    CONSTRAINT fk_credit_note_return FOREIGN KEY (sales_return_id) REFERENCES sales_return (id) ON DELETE RESTRICT,
    CONSTRAINT ck_credit_note_status CHECK (status IN ('OPEN', 'REDEEMED')),
    CONSTRAINT ck_credit_note_balance CHECK (amount > 0 AND balance >= 0 AND balance <= amount)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE credit_note_redemption (
    id              BINARY(16)     NOT NULL,
    credit_note_id  BINARY(16)     NOT NULL,
    bill_id         BINARY(16)     NOT NULL,
    amount          DECIMAL(18,2)  NOT NULL,
    reversed        BOOLEAN        NOT NULL,
    created_at      DATETIME(6)    NOT NULL,
    CONSTRAINT pk_credit_note_redemption PRIMARY KEY (id),
    CONSTRAINT fk_credit_note_redemption_note FOREIGN KEY (credit_note_id) REFERENCES credit_note (id) ON DELETE RESTRICT,
    CONSTRAINT fk_credit_note_redemption_bill FOREIGN KEY (bill_id) REFERENCES bill (id) ON DELETE RESTRICT,
    CONSTRAINT ck_credit_note_redemption CHECK (amount > 0)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
