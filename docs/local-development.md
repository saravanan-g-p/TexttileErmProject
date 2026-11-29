# Run the ERP on one PC

Everything runs locally: MySQL 8.4 (on this PC or another server), the four Spring Boot services and the
Angular dev server. No Docker, Kafka or Keycloak is needed.

## 1. Install

| Tool | Version | Check |
| --- | --- | --- |
| JDK | 25 (Temurin) | `java -version` |
| Maven | 3.9.6 or later | `mvn -v` |
| Node.js | 22.22.3+ or 24.15+ | `node -v` |
| MySQL Server | 8.4 | `mysql --version` |

## 2. Create the schemas and users (once)

1. Copy `infra/mysql/local/provision-local.sql` to a folder outside the repository.
2. Replace every `CHANGE_ME_...` password (letters, digits and underscore only).
3. Run it as a MySQL administrator: `mysql -u root -p < provision-local.sql`.

It creates four schemas (`master_data`, `purchase`, `inventory_sales`, `finance_reporting`), a migration
user and a runtime user for each. It never drops anything. The services create their tables at start.

## 3. Create the config folder (once)

1. Create `D:\erp-config` (or set `ERP_CONFIG_DIR` to another folder).
2. Copy the four files from `Java/config-examples`, dropping `.example`:
   `master-data-service.properties`, `purchase-service.properties`, `inventory-sales-service.properties`,
   `finance-reporting-service.properties`.
3. In each file set `ERP_DB_HOST`, `ERP_DB_PORT` and the two passwords you chose in step 2.
4. Set the same `ERP_EVENTS_TOKEN` in all four files (any long random text, letters and digits).
5. In `master-data-service.properties` set `ERP_BOOTSTRAP_ADMIN_PASSWORD` (8+ characters with a letter
   and a digit). The token signing key `jwt-signing-key.json` is created in this folder on first start.

This folder holds secrets. Keep it out of the repository and out of shared drives.

## 4. Start the services

PowerShell, from `Java`:

```powershell
.\start-services.ps1          # builds, then opens one window per service
.\start-services.ps1 -NoBuild # later starts
```

Linux or macOS: `./start-services.sh`, stop with `./stop-services.sh`.

| Service | Port | Health |
| --- | --- | --- |
| master-data-service (sign-in, organisation, catalog, partners) | 8081 | http://localhost:8081/actuator/health |
| purchase-service | 8082 | http://localhost:8082/actuator/health |
| inventory-sales-service | 8083 | http://localhost:8083/actuator/health |
| finance-reporting-service | 8084 | http://localhost:8084/actuator/health |

## 5. Start the web app

From `Angular`:

```bash
npm ci
npm run start:pos      # POS remote on http://localhost:4201 (keep it running)
npm run start:shell    # open http://localhost:4200
```

The dev server forwards `/api/<service>` to the ports above (`Angular/proxy.conf.json`).

Sign in as `admin` with the bootstrap password and choose a new one. Then, in order: create the legal
entity and locations, users, categories, products, vendors and prices, and the business flows are ready.

## Troubleshooting

| Symptom | Cause |
| --- | --- |
| A service stops at start with `Access denied for user` | Password in the config file differs from the SQL script |
| Every API call answers 401 | master-data-service is not running, or `ERP_OIDC_ISSUER_URI` differs from `ERP_AUTH_ISSUER` |
| Data saved in one service does not show in another | `ERP_EVENTS_TOKEN` differs between files, or a service is down; events are retried automatically once it is back |
| `erp.events.token must be set` at start | `ERP_EVENTS_TOKEN` missing in that service's file |
