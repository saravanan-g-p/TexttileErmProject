-- Manufacturing (Phase 3 Revision 2, Section 8; slice L11): production orders that consume fabric and trims
-- and produce finished goods. [PROVISIONAL] Costing is material plus piece rate: the output's unit cost is
-- the value of materials issued plus piece rate times quantity, divided by the quantity produced.

CREATE TABLE production_order (
    id                  BINARY(16)     NOT NULL,
    number              VARCHAR(50)    NOT NULL,
    location_id         BINARY(16)     NOT NULL,
    output_variant_id   BINARY(16)     NOT NULL,
    planned_quantity    DECIMAL(18,3)  NOT NULL,
    piece_rate          DECIMAL(18,4)  NOT NULL,
    status              VARCHAR(20)    CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    remarks             VARCHAR(500)   NULL,
    completed_quantity  DECIMAL(18,3)  NULL,
    material_cost       DECIMAL(18,2)  NOT NULL,
    labour_cost         DECIMAL(18,2)  NULL,
    unit_cost           DECIMAL(18,4)  NULL,
    completed_by        BINARY(16)     NULL,
    completed_at        DATETIME(6)    NULL,
    created_at          DATETIME(6)    NOT NULL,
    created_by          BINARY(16)     NOT NULL,
    updated_at          DATETIME(6)    NOT NULL,
    updated_by          BINARY(16)     NOT NULL,
    version             INT            NOT NULL,
    CONSTRAINT pk_production_order PRIMARY KEY (id),
    CONSTRAINT uk_production_order_number UNIQUE (number),
    CONSTRAINT ck_production_order_status CHECK (status IN ('DRAFT', 'RELEASED', 'IN_PROGRESS', 'COMPLETED', 'CANCELLED')),
    CONSTRAINT ck_production_order_quantity CHECK (planned_quantity > 0 AND piece_rate >= 0 AND material_cost >= 0),
    INDEX ix_production_order_location (location_id, status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE production_component (
    id                BINARY(16)     NOT NULL,
    order_id          BINARY(16)     NOT NULL,
    line_no           SMALLINT       NOT NULL,
    variant_id        BINARY(16)     NOT NULL,
    planned_quantity  DECIMAL(18,3)  NOT NULL,
    issued_quantity   DECIMAL(18,3)  NOT NULL,
    issued_value      DECIMAL(18,2)  NOT NULL,
    CONSTRAINT pk_production_component PRIMARY KEY (id),
    CONSTRAINT uk_production_component UNIQUE (order_id, line_no),
    CONSTRAINT fk_production_component_order FOREIGN KEY (order_id) REFERENCES production_order (id) ON DELETE RESTRICT,
    CONSTRAINT ck_production_component CHECK (planned_quantity > 0 AND issued_quantity >= 0)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
