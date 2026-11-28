# Textile Retail ERP

Multi-branch textile retail ERP: head office, one central warehouse, one garment unit and many branches.
This repository holds Release 1, built phase by phase from the approved designs:

- Phase 1 business analysis, Phase 2 architecture (its decision record is authoritative) and Phase 3 data
  design Revision 2. Links are in [docs/adr/0001-phase-4-scaffold.md](docs/adr/0001-phase-4-scaffold.md).

## What is here

| Path | What it is |
| --- | --- |
| `backend/` | Maven multi-module build (Java 25, Spring Boot 4.2, Spring Cloud 2026.0) |
| `backend/platform/platform-core` | UUIDv7 ids, IST business calendar, correlation ids, default-deny security, and the shared Flyway technical tables |
| `backend/platform/platform-test` | Testcontainers MySQL 8.4 provisioned exactly like production, plus the checks every service schema must pass |
| `backend/gateway/api-gateway` | Spring Cloud Gateway (Server Web MVC): routes `/api/{service}/v1/**` |
| `backend/services/*` | `master-data-service`, `purchase-service`, `inventory-sales-service`, `finance-reporting-service` (decision A1) |
| `frontend/` | Angular 22 workspace with Native Federation: `shell` host and `pos` remote |
| `infra/mysql/` | Schema and user provisioning template used by both Compose and the integration tests |
| `docker-compose.yml` | MySQL, the four services, the gateway and the web front end |

Business tables are not in this step. Each one arrives with its vertical slice, following the Phase 3
Flyway plan (Section 9.1).

## Run it

Requirements: Docker with Compose v2. For development outside Docker: JDK 25, Maven 3.9.6+, Node 22.22.3+.

```bash
cp .env.example .env        # set real passwords: letters, digits and underscore only
docker compose up --build
```

Open <http://localhost:8080>. The services start, run their own Flyway migrations with a migration user,
and then serve with a separate runtime user that cannot drop, alter or delete ledger, document or audit
rows.

## Build and test

```bash
# Backend: unit tests plus Testcontainers integration tests (Docker must be running)
cd backend && mvn verify
# Unit tests only
cd backend && mvn verify -DskipITs

# Frontend
cd frontend && npm ci && npm test && npm run build
# Local development: start the remote, then the shell
npm run start:pos     # http://localhost:4201
npm run start:shell   # http://localhost:4200
```

## Rules this code follows

- Business rules are never changed silently. Anything the designs mark `[UNRESOLVED-GST]`,
  `[UNRESOLVED-TAX-RULE]`, `[UNRESOLVED-ACCOUNTING]` or `[PROVISIONAL]` stays configuration and is not
  finalised in code without approval.
- Each service owns one schema and never reads another service's tables (A7). The database enforces it:
  each runtime user has table-level grants in its own schema only.
- Flyway scripts are immutable once they have run in a shared environment; fixes are new versions.
- Angular components keep separate `.html`, `.css` and `.ts` files, are standalone and use OnPush.
