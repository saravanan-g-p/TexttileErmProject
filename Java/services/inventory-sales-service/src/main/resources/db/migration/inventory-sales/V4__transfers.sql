-- Transfers between sites (Phase 3 Revision 2, Section 5.3; slice L9). Requested, then dispatched into the
-- destination's IN_TRANSIT location, then received; what does not arrive is posted as TRANSIT_SHORTAGE.
-- A partial roll is cut at dispatch into a child roll with its own label (Phase 3 decision).

CREATE TABLE stock_transfer (
    id                 BINARY(16)     NOT NULL,
    number             VARCHAR(50)    NOT NULL,
    from_location_id   BINARY(16)     NOT NULL,
    to_location_id     BINARY(16)     NOT NULL,
    status             VARCHAR(20)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    remarks            VARCHAR(500)   NULL,
    requested_by       BINARY(16)     NOT NULL,
    requested_at       DATETIME(6)    NOT NULL,
    dispatched_by      BINARY(16)     NULL,
    dispatched_at      DATETIME(6)    NULL,
    received_by        BINARY(16)     NULL,
    received_at        DATETIME(6)    NULL,
    updated_at         DATETIME(6)    NOT NULL,
    updated_by         BINARY(16)     NOT NULL,
    version            INT            NOT NULL,
    CONSTRAINT pk_stock_transfer PRIMARY KEY (id),
    CONSTRAINT uk_stock_transfer_number UNIQUE (number),
    CONSTRAINT ck_stock_transfer_status CHECK (status IN ('REQUESTED', 'DISPATCHED', 'RECEIVED', 'CANCELLED')),
    CONSTRAINT ck_stock_transfer_sites CHECK (from_location_id <> to_location_id),
    INDEX ix_stock_transfer_from (from_location_id, status),
    INDEX ix_stock_transfer_to (to_location_id, status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE stock_transfer_line (
    id                   BINARY(16)     NOT NULL,
    transfer_id          BINARY(16)     NOT NULL,
    line_no              SMALLINT       NOT NULL,
    variant_id           BINARY(16)     NOT NULL,
    requested_quantity   DECIMAL(18,3)  NOT NULL,
    dispatched_quantity  DECIMAL(18,3)  NOT NULL,
    received_quantity    DECIMAL(18,3)  NOT NULL,
    shortage_quantity    DECIMAL(18,3)  NOT NULL,
    CONSTRAINT pk_stock_transfer_line PRIMARY KEY (id),
    CONSTRAINT uk_stock_transfer_line UNIQUE (transfer_id, line_no),
    CONSTRAINT fk_stock_transfer_line_header FOREIGN KEY (transfer_id) REFERENCES stock_transfer (id) ON DELETE RESTRICT,
    CONSTRAINT ck_stock_transfer_line_quantity CHECK (requested_quantity > 0 AND dispatched_quantity >= 0 AND received_quantity >= 0
        AND shortage_quantity >= 0 AND received_quantity + shortage_quantity <= dispatched_quantity)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- The rolls, pieces and lots sent on a tracked line (after any cut at dispatch).
CREATE TABLE stock_transfer_unit (
    id                 BINARY(16)     NOT NULL,
    transfer_line_id   BINARY(16)     NOT NULL,
    stock_unit_id      BINARY(16)     NOT NULL,
    cut_from_unit_id   BINARY(16)     NULL,
    quantity           DECIMAL(18,3)  NOT NULL,
    received_quantity  DECIMAL(18,3)  NULL,
    CONSTRAINT pk_stock_transfer_unit PRIMARY KEY (id),
    CONSTRAINT uk_stock_transfer_unit UNIQUE (transfer_line_id, stock_unit_id),
    CONSTRAINT fk_stock_transfer_unit_line FOREIGN KEY (transfer_line_id) REFERENCES stock_transfer_line (id) ON DELETE RESTRICT,
    CONSTRAINT fk_stock_transfer_unit_unit FOREIGN KEY (stock_unit_id) REFERENCES stock_unit (id) ON DELETE RESTRICT,
    CONSTRAINT ck_stock_transfer_unit_quantity CHECK (quantity > 0)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
