-- Local MySQL 8.4 provisioning for the four ERP services: one schema and two users per service
-- (decision A7). Rendered from infra/mysql/provision-service-schema.sql.tpl.
--
-- Run once as an administrator, for example:
--   mysql -u root -p < provision-local.sql
-- Before running, replace every CHANGE_ME password with your own (letters, digits and underscore) and use
-- the same values in D:\erp-config\<service>.properties. This file must keep the placeholders when
-- committed: put your edited copy outside the repository.
--
-- Safe to re-run: it creates what is missing and never drops or changes existing data. Flyway creates the
-- tables and grants the runtime users their table rights when each service starts.

-- master_data
CREATE DATABASE IF NOT EXISTS `master_data` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE USER IF NOT EXISTS 'master_data_migrator'@'%' IDENTIFIED BY 'CHANGE_ME_md_migration_pw1';
CREATE USER IF NOT EXISTS 'master_data_app'@'%' IDENTIFIED BY 'CHANGE_ME_md_runtime_pw1';
GRANT ALL PRIVILEGES ON `master_data`.* TO 'master_data_migrator'@'%' WITH GRANT OPTION;

-- purchase
CREATE DATABASE IF NOT EXISTS `purchase` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE USER IF NOT EXISTS 'purchase_migrator'@'%' IDENTIFIED BY 'CHANGE_ME_pu_migration_pw1';
CREATE USER IF NOT EXISTS 'purchase_app'@'%' IDENTIFIED BY 'CHANGE_ME_pu_runtime_pw1';
GRANT ALL PRIVILEGES ON `purchase`.* TO 'purchase_migrator'@'%' WITH GRANT OPTION;

-- inventory_sales
CREATE DATABASE IF NOT EXISTS `inventory_sales` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE USER IF NOT EXISTS 'inventory_sales_migrator'@'%' IDENTIFIED BY 'CHANGE_ME_is_migration_pw1';
CREATE USER IF NOT EXISTS 'inventory_sales_app'@'%' IDENTIFIED BY 'CHANGE_ME_is_runtime_pw1';
GRANT ALL PRIVILEGES ON `inventory_sales`.* TO 'inventory_sales_migrator'@'%' WITH GRANT OPTION;

-- finance_reporting
CREATE DATABASE IF NOT EXISTS `finance_reporting` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE USER IF NOT EXISTS 'finance_reporting_migrator'@'%' IDENTIFIED BY 'CHANGE_ME_fr_migration_pw1';
CREATE USER IF NOT EXISTS 'finance_reporting_app'@'%' IDENTIFIED BY 'CHANGE_ME_fr_runtime_pw1';
GRANT ALL PRIVILEGES ON `finance_reporting`.* TO 'finance_reporting_migrator'@'%' WITH GRANT OPTION;
