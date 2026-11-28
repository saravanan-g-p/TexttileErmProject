-- Runtime grants for master-data business tables. Runs after every migrate as the migration user, next
-- to the shared platform grants. GRANT is idempotent.
--
-- Masters are never physically deleted (Phase 3, Section 1): the runtime user gets SELECT, INSERT and
-- UPDATE only, so a bug cannot remove a location that stock, documents or events still refer to.

GRANT SELECT, INSERT, UPDATE ON `${flyway:defaultSchema}`.legal_entity TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE ON `${flyway:defaultSchema}`.tax_registration TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE ON `${flyway:defaultSchema}`.location TO '${runtime_user}'@'${runtime_user_host}';
