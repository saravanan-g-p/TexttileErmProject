-- Runtime grants for inventory-sales business tables. Runs after every migrate as the migration user.
-- Read models are rebuilt from events, so they allow DELETE. The stock ledger is append-only.

GRANT SELECT, INSERT, UPDATE, DELETE ON `${flyway:defaultSchema}`.rm_location TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${flyway:defaultSchema}`.rm_variant TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${flyway:defaultSchema}`.rm_barcode TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${flyway:defaultSchema}`.rm_price TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${flyway:defaultSchema}`.rm_payment_method TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT ON `${flyway:defaultSchema}`.stock_unit TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, UPDATE ON `${flyway:defaultSchema}`.label_counter TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE ON `${flyway:defaultSchema}`.stock_balance TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE ON `${flyway:defaultSchema}`.variant_cost TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT ON `${flyway:defaultSchema}`.stock_ledger TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE ON `${flyway:defaultSchema}`.stock_adjustment TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE (stock_unit_id) ON `${flyway:defaultSchema}`.stock_adjustment_line TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE ON `${flyway:defaultSchema}`.stock_transfer TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE ON `${flyway:defaultSchema}`.stock_transfer_line TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE ON `${flyway:defaultSchema}`.stock_transfer_unit TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE ON `${flyway:defaultSchema}`.customer TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE ON `${flyway:defaultSchema}`.pos_day TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE ON `${flyway:defaultSchema}`.bill TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE (returned_quantity) ON `${flyway:defaultSchema}`.bill_line TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT ON `${flyway:defaultSchema}`.bill_payment TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT ON `${flyway:defaultSchema}`.sales_return TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT ON `${flyway:defaultSchema}`.sales_return_line TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE ON `${flyway:defaultSchema}`.credit_note TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE ON `${flyway:defaultSchema}`.credit_note_redemption TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE ON `${flyway:defaultSchema}`.production_order TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE ON `${flyway:defaultSchema}`.production_component TO '${runtime_user}'@'${runtime_user_host}';
