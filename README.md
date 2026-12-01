# Textile Retail ERP

Multi-branch textile retail ERP: head office, one central warehouse, one garment unit and many branches.
This repository holds Release 1, built phase by phase from the approved designs:

- Phase 1 business analysis, Phase 2 architecture (its decision record is authoritative) and Phase 3 data
  design Revision 2. Links are in [docs/adr/0001-phase-4-scaffold.md](docs/adr/0001-phase-4-scaffold.md).
- Slice 1, organisation and locations: [docs/adr/0002-organisation-and-locations.md](docs/adr/0002-organisation-and-locations.md).
- Platform for the local run (config, events, numbering, sign-in): [docs/adr/0004-platform-local-run-events-sign-in.md](docs/adr/0004-platform-local-run-events-sign-in.md).

**Run it on one PC:** [docs/local-development.md](docs/local-development.md).
**Deploy on Tomcat 11:** [docs/tomcat-deployment.md](docs/tomcat-deployment.md).

## What is here

| Path | What it is |
| --- | --- |
| `Java/` | Maven multi-module build (Java 25, Spring Boot 4.2, Spring Cloud 2026.0) |
| `Java/platform/platform-core` | UUIDv7 ids, IST business calendar, correlation ids, OIDC resource-server and default-deny security, Problem Details errors, ETag checks, outbox and audit writers, and the shared Flyway technical tables |
| `Java/platform/platform-test` | Testcontainers MySQL 8.4 provisioned exactly like production, a local OIDC issuer that signs test tokens, and the checks every service schema must pass |
| `Java/gateway/api-gateway` | Spring Cloud Gateway (Server Web MVC): routes `/api/{service}/v1/**` |
| `Java/services/*` | `master-data-service`, `purchase-service`, `inventory-sales-service`, `finance-reporting-service` (decision A1) |
| `Angular/` | Angular 22 workspace with Native Federation: `shell` host and `pos` remote |
| `infra/mysql/` | Schema and user provisioning template used by both Compose and the integration tests |
| `infra/tomcat/` | Build scripts and Tomcat settings for the WAR deployment |
| `docker-compose.yml` | MySQL, the four services, the gateway and the web front end |

Release 1 covers sign-in and access, organisation, catalog and prices, vendors, purchasing (orders, receipts with
QC, invoices with three-way match, returns, debit notes), inventory (stock ledger, adjustments, transfers),
manufacturing, the POS (bills, returns, credit notes, day close), vendor payments, voucher export and reports.

## APIs so far

All under `/api/master-data/v1`. Callers need a bearer token from `POST /api/master-data/v1/auth/login` (or another
OpenID Connect issuer set in `ERP_OIDC_ISSUER_URI`). Writes also need a permission in
the token's `permissions` claim. Updates need `If-Match` with the ETag from the last read.

| Resource | Operations | Write permission |
| --- | --- | --- |
| `/auth/login`, `/auth/me`, `/auth/change-password` | sign in, current user, change own password | none |
| `/users` | paged search, get, create, update roles and locations, `:reset-password`, `:unlock`, `:deactivate`, `:activate` | `access.user.manage` |
| `/roles`, `/permissions` | list, get, create, update permissions, `:deactivate`, `:activate`; permission catalog | `access.role.manage` |
| `/legal-entities` | list, get, create, update name, `:deactivate`, `:activate` | `org.legal-entity.manage` |
| `/tax-registrations` | list, get, create, update type and end date | `org.tax-registration.manage` |
| `/locations` | paged search, get, create site (sub-locations follow), update, `:deactivate`, `:activate` | `org.location.manage` |
| `/uoms` | list, get (seeded MTR, PCS, ROLL, BDL; read-only) | none |
| `/categories` | paged search (`parentId=root` for the top level), get with path, create, update, `:deactivate`, `:activate` | `catalog.category.manage` |
| `/brands` | paged search, get, create, update, `:deactivate`, `:activate` | `catalog.brand.manage` |
| `/products` | paged search, get with variants and conversions, create with first variants, update, `:deactivate`, `:activate`, add variant, add unit conversion | `catalog.product.manage` |
| `/variants` | paged search (`productId`, exact `sku`), get with barcodes, update MRP and attributes, `:deactivate`, `:activate` | `catalog.product.manage` |
| `/variants/{id}/barcodes`, `/barcodes/{code}` | issue an EAN-13 (prefix 21) or register a vendor code, exact lookup, `:deactivate` (never reactivated) | `catalog.barcode.manage` |

Catalog rules and the `catalog.variant.changed.v1` event are described in
[ADR 0003](docs/adr/0003-catalog-core.md).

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
cd Java && mvn verify
# Unit tests only
cd Java && mvn verify -DskipITs

# Frontend
cd Angular && npm ci && npm test && npm run build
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
