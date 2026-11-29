-- Runtime grants for the finance tables (A7: the app user never owns or alters the schema). Rerun on every
-- migrate, so a new table is never left without them. Ledgers, registers and vouchers are append only.
GRANT SELECT, INSERT, UPDATE, DELETE ON `${flyway:defaultSchema}`.rm_vendor TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${flyway:defaultSchema}`.rm_location TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT ON `${flyway:defaultSchema}`.payable_invoice TO '${runtime_user}'@'${runtime_user_host}';
GRANT UPDATE (settled_amount) ON `${flyway:defaultSchema}`.payable_invoice TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT ON `${flyway:defaultSchema}`.payable_debit_note TO '${runtime_user}'@'${runtime_user_host}';
GRANT UPDATE (unallocated_amount) ON `${flyway:defaultSchema}`.payable_debit_note TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE ON `${flyway:defaultSchema}`.vendor_payment TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, DELETE ON `${flyway:defaultSchema}`.vendor_settlement TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT ON `${flyway:defaultSchema}`.vendor_ledger_entry TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT ON `${flyway:defaultSchema}`.sales_register TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT ON `${flyway:defaultSchema}`.sales_receipt TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT ON `${flyway:defaultSchema}`.sales_day_close TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT ON `${flyway:defaultSchema}`.production_register TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT ON `${flyway:defaultSchema}`.voucher_export_batch TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT ON `${flyway:defaultSchema}`.voucher TO '${runtime_user}'@'${runtime_user_host}';
GRANT UPDATE (export_batch_id) ON `${flyway:defaultSchema}`.voucher TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT ON `${flyway:defaultSchema}`.voucher_line TO '${runtime_user}'@'${runtime_user_host}';
