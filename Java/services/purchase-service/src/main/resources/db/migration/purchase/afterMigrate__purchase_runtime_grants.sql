-- Runtime grants for the purchase tables (A7: the app user never owns or alters the schema). Rerun on every
-- migrate, so a new table is never left without them. Returns and debit notes are written once.
GRANT SELECT, INSERT, UPDATE, DELETE ON `${flyway:defaultSchema}`.rm_vendor TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${flyway:defaultSchema}`.rm_location TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${flyway:defaultSchema}`.rm_variant TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE ON `${flyway:defaultSchema}`.purchase_order TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${flyway:defaultSchema}`.purchase_order_line TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE ON `${flyway:defaultSchema}`.grn TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${flyway:defaultSchema}`.grn_line TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${flyway:defaultSchema}`.grn_line_unit TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT ON `${flyway:defaultSchema}`.purchase_return TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT ON `${flyway:defaultSchema}`.purchase_return_line TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT ON `${flyway:defaultSchema}`.debit_note TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE ON `${flyway:defaultSchema}`.vendor_invoice TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${flyway:defaultSchema}`.vendor_invoice_line TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE ON `${flyway:defaultSchema}`.cost_adjustment_request TO '${runtime_user}'@'${runtime_user_host}';
