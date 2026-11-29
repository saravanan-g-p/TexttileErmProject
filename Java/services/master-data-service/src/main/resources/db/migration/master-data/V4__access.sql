-- Access (Phase 3, Section 3.1 access tables; platform plan L3): ERP users, roles, role permissions,
-- user roles and the locations each user may work at. Passwords are stored only as bcrypt hashes.
--
-- The ERP signs its own tokens (ADR 0004): the services keep validating standard OIDC bearer tokens, so an
-- external identity provider can replace the built-in sign-in later by changing the issuer URI only.

CREATE TABLE access_role (
    id           BINARY(16)    NOT NULL,
    code         VARCHAR(40)   CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    name         VARCHAR(80)   NOT NULL,
    description  VARCHAR(300)  NULL,
    -- A super role receives every permission in the catalog, including ones added in later releases.
    is_super     BOOLEAN       NOT NULL DEFAULT FALSE,
    is_system    BOOLEAN       NOT NULL DEFAULT FALSE,
    is_active    BOOLEAN       NOT NULL,
    created_at   DATETIME(6)   NOT NULL,
    created_by   BINARY(16)    NOT NULL,
    updated_at   DATETIME(6)   NOT NULL,
    updated_by   BINARY(16)    NOT NULL,
    version      INT           NOT NULL,
    CONSTRAINT pk_access_role PRIMARY KEY (id),
    CONSTRAINT uk_access_role_code UNIQUE (code),
    CONSTRAINT ck_access_role_version CHECK (version >= 0)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE access_role_permission (
    role_id     BINARY(16)   NOT NULL,
    permission  VARCHAR(80)  CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    CONSTRAINT pk_access_role_permission PRIMARY KEY (role_id, permission),
    CONSTRAINT fk_access_role_permission_role FOREIGN KEY (role_id) REFERENCES access_role (id) ON DELETE RESTRICT
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE app_user (
    id                   BINARY(16)    NOT NULL,
    username             VARCHAR(40)   CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    display_name         VARCHAR(120)  NOT NULL,
    password_hash        VARCHAR(100)  CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    must_change_password BOOLEAN       NOT NULL DEFAULT FALSE,
    all_locations        BOOLEAN       NOT NULL DEFAULT FALSE,
    default_location_id  BINARY(16)    NULL,
    failed_attempts      INT           NOT NULL DEFAULT 0,
    locked_until         DATETIME(6)   NULL,
    last_login_at        DATETIME(6)   NULL,
    is_active            BOOLEAN       NOT NULL,
    created_at           DATETIME(6)   NOT NULL,
    created_by           BINARY(16)    NOT NULL,
    updated_at           DATETIME(6)   NOT NULL,
    updated_by           BINARY(16)    NOT NULL,
    version              INT           NOT NULL,
    CONSTRAINT pk_app_user PRIMARY KEY (id),
    CONSTRAINT uk_app_user_username UNIQUE (username),
    CONSTRAINT fk_app_user_default_location FOREIGN KEY (default_location_id) REFERENCES location (id) ON DELETE RESTRICT,
    CONSTRAINT ck_app_user_username CHECK (username REGEXP '^[a-z0-9][a-z0-9._-]{2,39}$'),
    CONSTRAINT ck_app_user_attempts CHECK (failed_attempts >= 0),
    CONSTRAINT ck_app_user_version CHECK (version >= 0),
    INDEX ix_app_user_default_location (default_location_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE app_user_role (
    user_id  BINARY(16)  NOT NULL,
    role_id  BINARY(16)  NOT NULL,
    CONSTRAINT pk_app_user_role PRIMARY KEY (user_id, role_id),
    CONSTRAINT fk_app_user_role_user FOREIGN KEY (user_id) REFERENCES app_user (id) ON DELETE RESTRICT,
    CONSTRAINT fk_app_user_role_role FOREIGN KEY (role_id) REFERENCES access_role (id) ON DELETE RESTRICT,
    INDEX ix_app_user_role_role (role_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE app_user_location (
    user_id      BINARY(16)  NOT NULL,
    location_id  BINARY(16)  NOT NULL,
    CONSTRAINT pk_app_user_location PRIMARY KEY (user_id, location_id),
    CONSTRAINT fk_app_user_location_user FOREIGN KEY (user_id) REFERENCES app_user (id) ON DELETE RESTRICT,
    CONSTRAINT fk_app_user_location_location FOREIGN KEY (location_id) REFERENCES location (id) ON DELETE RESTRICT,
    INDEX ix_app_user_location_location (location_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Starting roles (proposal P9, provisional: edit them on the Roles screen). ADMIN is the super role.
INSERT INTO access_role (id, code, name, description, is_super, is_system, is_active, created_at, created_by, updated_at, updated_by, version) VALUES
    (UUID_TO_BIN('019ac9a0-0000-7000-8000-000000000101'), 'ADMIN', 'Administrator', 'Every permission, including ones added later', TRUE, TRUE, TRUE, '2026-11-28 00:00:00', UUID_TO_BIN('00000000-0000-0000-0000-000000000000'), '2026-11-28 00:00:00', UUID_TO_BIN('00000000-0000-0000-0000-000000000000'), 0),
    (UUID_TO_BIN('019ac9a0-0000-7000-8000-000000000102'), 'STORE_MANAGER', 'Store manager', 'Runs a branch: billing, returns, stock, transfers and day close', FALSE, FALSE, TRUE, '2026-11-28 00:00:00', UUID_TO_BIN('00000000-0000-0000-0000-000000000000'), '2026-11-28 00:00:00', UUID_TO_BIN('00000000-0000-0000-0000-000000000000'), 0),
    (UUID_TO_BIN('019ac9a0-0000-7000-8000-000000000103'), 'CASHIER', 'Cashier', 'Bills and returns at the counter', FALSE, FALSE, TRUE, '2026-11-28 00:00:00', UUID_TO_BIN('00000000-0000-0000-0000-000000000000'), '2026-11-28 00:00:00', UUID_TO_BIN('00000000-0000-0000-0000-000000000000'), 0),
    (UUID_TO_BIN('019ac9a0-0000-7000-8000-000000000104'), 'PURCHASE_OFFICER', 'Purchase officer', 'Vendors, purchase orders and vendor invoices', FALSE, FALSE, TRUE, '2026-11-28 00:00:00', UUID_TO_BIN('00000000-0000-0000-0000-000000000000'), '2026-11-28 00:00:00', UUID_TO_BIN('00000000-0000-0000-0000-000000000000'), 0),
    (UUID_TO_BIN('019ac9a0-0000-7000-8000-000000000105'), 'WAREHOUSE', 'Warehouse staff', 'Goods receipt, quality check, transfers and stock', FALSE, FALSE, TRUE, '2026-11-28 00:00:00', UUID_TO_BIN('00000000-0000-0000-0000-000000000000'), '2026-11-28 00:00:00', UUID_TO_BIN('00000000-0000-0000-0000-000000000000'), 0),
    (UUID_TO_BIN('019ac9a0-0000-7000-8000-000000000106'), 'ACCOUNTANT', 'Accountant', 'Ledgers, payments, voucher export and reports', FALSE, FALSE, TRUE, '2026-11-28 00:00:00', UUID_TO_BIN('00000000-0000-0000-0000-000000000000'), '2026-11-28 00:00:00', UUID_TO_BIN('00000000-0000-0000-0000-000000000000'), 0),
    (UUID_TO_BIN('019ac9a0-0000-7000-8000-000000000107'), 'PRODUCTION', 'Production supervisor', 'Production orders, material issue and completion', FALSE, FALSE, TRUE, '2026-11-28 00:00:00', UUID_TO_BIN('00000000-0000-0000-0000-000000000000'), '2026-11-28 00:00:00', UUID_TO_BIN('00000000-0000-0000-0000-000000000000'), 0);

INSERT INTO access_role_permission (role_id, permission)
SELECT r.id, p.permission FROM access_role r JOIN (
    SELECT 'STORE_MANAGER' AS role_code, 'pos.bill.create' AS permission UNION ALL
    SELECT 'STORE_MANAGER', 'pos.bill.discount-override' UNION ALL
    SELECT 'STORE_MANAGER', 'pos.bill.cancel' UNION ALL
    SELECT 'STORE_MANAGER', 'pos.return.create' UNION ALL
    SELECT 'STORE_MANAGER', 'pos.day.close' UNION ALL
    SELECT 'STORE_MANAGER', 'inventory.stock.view' UNION ALL
    SELECT 'STORE_MANAGER', 'inventory.stock.adjust' UNION ALL
    SELECT 'STORE_MANAGER', 'inventory.transfer.manage' UNION ALL
    SELECT 'STORE_MANAGER', 'inventory.transfer.dispatch' UNION ALL
    SELECT 'STORE_MANAGER', 'inventory.transfer.receive' UNION ALL
    SELECT 'STORE_MANAGER', 'partner.customer.manage' UNION ALL
    SELECT 'STORE_MANAGER', 'catalog.barcode.manage' UNION ALL
    SELECT 'STORE_MANAGER', 'report.view' UNION ALL
    SELECT 'CASHIER', 'pos.bill.create' UNION ALL
    SELECT 'CASHIER', 'pos.return.create' UNION ALL
    SELECT 'CASHIER', 'partner.customer.manage' UNION ALL
    SELECT 'PURCHASE_OFFICER', 'partner.vendor.manage' UNION ALL
    SELECT 'PURCHASE_OFFICER', 'purchase.order.manage' UNION ALL
    SELECT 'PURCHASE_OFFICER', 'purchase.return.manage' UNION ALL
    SELECT 'PURCHASE_OFFICER', 'purchase.invoice.manage' UNION ALL
    SELECT 'PURCHASE_OFFICER', 'inventory.stock.view' UNION ALL
    SELECT 'PURCHASE_OFFICER', 'report.view' UNION ALL
    SELECT 'WAREHOUSE', 'purchase.grn.post' UNION ALL
    SELECT 'WAREHOUSE', 'purchase.qc.record' UNION ALL
    SELECT 'WAREHOUSE', 'inventory.stock.view' UNION ALL
    SELECT 'WAREHOUSE', 'inventory.stock.adjust' UNION ALL
    SELECT 'WAREHOUSE', 'inventory.transfer.manage' UNION ALL
    SELECT 'WAREHOUSE', 'inventory.transfer.dispatch' UNION ALL
    SELECT 'WAREHOUSE', 'inventory.transfer.receive' UNION ALL
    SELECT 'WAREHOUSE', 'catalog.barcode.manage' UNION ALL
    SELECT 'ACCOUNTANT', 'finance.ledger.view' UNION ALL
    SELECT 'ACCOUNTANT', 'finance.payment.record' UNION ALL
    SELECT 'ACCOUNTANT', 'finance.voucher.export' UNION ALL
    SELECT 'ACCOUNTANT', 'purchase.invoice.manage' UNION ALL
    SELECT 'ACCOUNTANT', 'inventory.stock.view' UNION ALL
    SELECT 'ACCOUNTANT', 'report.view' UNION ALL
    SELECT 'PRODUCTION', 'mfg.order.manage' UNION ALL
    SELECT 'PRODUCTION', 'mfg.order.complete' UNION ALL
    SELECT 'PRODUCTION', 'inventory.stock.view'
) p ON p.role_code = r.code;
