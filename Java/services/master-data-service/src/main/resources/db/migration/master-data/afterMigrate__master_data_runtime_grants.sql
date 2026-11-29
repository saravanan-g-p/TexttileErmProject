-- Runtime grants for master-data business tables. Runs after every migrate as the migration user, next
-- to the shared platform grants. GRANT is idempotent.
--
-- Masters are never physically deleted (Phase 3, Section 1): the runtime user gets SELECT, INSERT and
-- UPDATE only, so a bug cannot remove a location that stock, documents or events still refer to.

GRANT SELECT, INSERT, UPDATE ON `${flyway:defaultSchema}`.legal_entity TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE ON `${flyway:defaultSchema}`.tax_registration TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE ON `${flyway:defaultSchema}`.location TO '${runtime_user}'@'${runtime_user_host}';

-- Catalog (V3). Units are seeded and read-only (decision D5). Conversions are append-only: a change is a new
-- row with a later effective date, so the runtime user cannot update one. The barcode counter row is only
-- ever advanced.
GRANT SELECT ON `${flyway:defaultSchema}`.uom TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE ON `${flyway:defaultSchema}`.category TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE ON `${flyway:defaultSchema}`.brand TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE ON `${flyway:defaultSchema}`.product TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE ON `${flyway:defaultSchema}`.variant TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE ON `${flyway:defaultSchema}`.barcode TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, UPDATE ON `${flyway:defaultSchema}`.barcode_counter TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT ON `${flyway:defaultSchema}`.uom_conversion TO '${runtime_user}'@'${runtime_user_host}';

-- Access (V4). Role permissions and user role or location links are replaced as a set, so the runtime user
-- may delete those link rows; users and roles themselves are never deleted, only deactivated.
GRANT SELECT, INSERT, UPDATE ON `${flyway:defaultSchema}`.access_role TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, DELETE ON `${flyway:defaultSchema}`.access_role_permission TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE ON `${flyway:defaultSchema}`.app_user TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, DELETE ON `${flyway:defaultSchema}`.app_user_role TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, DELETE ON `${flyway:defaultSchema}`.app_user_location TO '${runtime_user}'@'${runtime_user_host}';

-- Partners, payment methods and prices (V5). Prices are append-only.
GRANT SELECT, INSERT, UPDATE ON `${flyway:defaultSchema}`.vendor TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE ON `${flyway:defaultSchema}`.payment_method TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT ON `${flyway:defaultSchema}`.selling_price TO '${runtime_user}'@'${runtime_user_host}';
