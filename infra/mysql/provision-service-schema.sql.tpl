-- Provisions one service schema (Phase 2 decision A7: one MySQL server, one schema and database users per
-- service). This template is the single source of truth: the Docker Compose init script and the
-- integration tests (platform-test) both render it.
--
-- Two users per service:
--   migration user: owns the schema's DDL and runs Flyway at startup. It holds rights on this schema only,
--                   WITH GRANT OPTION so the Flyway afterMigrate callbacks can grant table-level rights.
--   runtime user:   used by the connection pool. Created with no privileges at all; Flyway grants it
--                   table-level DML only (review item L6), so it can never DROP, ALTER or delete ledger,
--                   document or audit rows.
-- Placeholders are replaced by the caller after validating them (letters, digits and underscore only).

CREATE DATABASE IF NOT EXISTS `${schema}` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE USER IF NOT EXISTS '${migration_user}'@'%' IDENTIFIED BY '${migration_password}';
CREATE USER IF NOT EXISTS '${runtime_user}'@'%' IDENTIFIED BY '${runtime_password}';
GRANT ALL PRIVILEGES ON `${schema}`.* TO '${migration_user}'@'%' WITH GRANT OPTION;
