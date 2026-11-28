-- Runtime grants for the shared technical tables (review item L6). Runs after every migrate, as the
-- migration user, which holds GRANT OPTION on this schema only. GRANT is idempotent.
--
-- Rules: the runtime user gets exactly what the application needs, table by table. DELETE exists only
-- where a cleanup job or a projection rebuild needs it: expired idempotency rows, outbox rows that have
-- been moved to the archive, and processed_event rows of a handler being rebuilt. Audit and archive
-- tables are insert-and-read only. No schema-wide grant is given, so a new business table has no runtime
-- access until its own service grants script says so.
--
-- Placeholders: ${runtime_user} and ${runtime_user_host} come from spring.flyway.placeholders.

GRANT SELECT, INSERT, UPDATE, DELETE ON `${flyway:defaultSchema}`.outbox_event TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE ON `${flyway:defaultSchema}`.outbox_relay_lease TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT ON `${flyway:defaultSchema}`.outbox_event_archive TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, DELETE ON `${flyway:defaultSchema}`.processed_event TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE, DELETE ON `${flyway:defaultSchema}`.idempotency_request TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE ON `${flyway:defaultSchema}`.document_series TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT, UPDATE ON `${flyway:defaultSchema}`.document_counter TO '${runtime_user}'@'${runtime_user_host}';
GRANT SELECT, INSERT ON `${flyway:defaultSchema}`.audit_log TO '${runtime_user}'@'${runtime_user_host}';
-- Read-only, so readiness can report which migrations are applied.
GRANT SELECT ON `${flyway:defaultSchema}`.flyway_schema_history TO '${runtime_user}'@'${runtime_user_host}';
