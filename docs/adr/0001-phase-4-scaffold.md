# ADR 0001: Phase 4 scaffold

- Status: proposed in the first Phase 4 pull request
- Date: 2026-11-28
- Inputs: [Phase 1 analysis](https://claude.ai/artifact/3ukFArYJPcphEF7Y12mZJb),
  [Phase 2 architecture and decision record](https://claude.ai/artifact/PzbdGjWRwjUwvwGpucYv7o),
  [Phase 3 data design, Revision 2 (approved)](https://claude.ai/artifact/469RCZVZfYEbU5oceTwn7g),
  [Phase 3 review](https://claude.ai/artifact/AYfYa6Nh2NQLWPWxoDVt7w)

## Context

Phase 4 starts from an empty repository. This first step builds the skeleton every later vertical slice
depends on: the build, the four services and gateway, the shell and the first remote, the database
provisioning, and Docker Compose. It contains no business tables and no business logic.

## Versions (checked against official sources on 2026-11-28)

| Component | Version | Source and reason |
| --- | --- | --- |
| Java | 25 (Temurin 25.0.5.1 LTS) | Phase 2 decision |
| Spring Boot | 4.2.0 | Maven Central, GA 2026-11-19 |
| Spring Cloud | 2026.0.0 | Maven Central; its BOM is built against Boot 4.2.0, so the pair is aligned |
| Spring Cloud Gateway | 5.1.0, Server Web MVC | From the Spring Cloud BOM; servlet stack like the services |
| Flyway | 12.11.0 | Managed by Boot 4.2.0 |
| MySQL Connector/J | 26.10.0 | Managed by Boot 4.2.0 |
| Testcontainers | 2.0.5 | Managed by Boot 4.2.0 |
| MySQL server | 8.4.13 | Docker Hub `mysql:8.4.13`, the 8.4 LTS line from Phase 2 |
| Angular | 22.2.7 | npm. 22.3.0 is out, but Native Federation 22.3.0 was published one day ago; 22.2.x is the latest pair with some field time |
| Native Federation | 22.2.5 | npm; requires `@angular/build ~22.2.0` |
| Node | 22.22.x | Meets Angular 22's engine range |

## Decisions taken in this step

1. **Shared technical tables live in `platform-core`.** `V1__technical_tables.sql` (outbox, relay lease,
   outbox archive, processed_event, idempotency_request, document_series, document_counter, audit_log) is
   identical in every schema (Phase 3, Section 2), so each service runs the same script from
   `classpath:db/migration/platform` inside its own schema and its own Flyway history. Service-specific
   migrations start at V2 in `classpath:db/migration/<service>`, added with the first business table.
2. **Two database users per service.** A migration user owns DDL for one schema; the runtime user starts
   with no privileges and is granted table-level DML by a Flyway `afterMigrate` callback. This closes
   review item **L6**: DELETE exists only on `idempotency_request`, `outbox_event` (rows moved to the
   archive) and `processed_event` (projection rebuilds). `audit_log` and `outbox_event_archive` are
   insert-and-read only. Integration tests prove each of these against MySQL 8.4.
3. **One provisioning template.** `infra/mysql/provision-service-schema.sql.tpl` is rendered by the
   Compose init script and by the tests, so they cannot drift.
4. **Default-deny security until A5 is decided.** Services expose only health and info; every other path
   returns 401. The gateway forwards only `/api/{service}/v1/**`. No login, user store or token handling is
   faked. The OAuth2 resource-server chain replaces this once the identity provider is approved.
5. **Static gateway routes.** Eureka (A8) is still open, so service addresses come from configuration.
6. **Correlation ids** are accepted only when they fit the `VARCHAR(64)` columns and a safe character set;
   otherwise a UUIDv7 is generated. The gateway forwards the id and returns exactly one copy.
7. **Frontend startup** fetches `config.json` and `federation.manifest.json` before bootstrapping, so one
   build runs in every environment (Phase 2, Section 6.5). A module appears in navigation only when its
   remote is in the manifest, and a remote that fails to load shows a retry page instead of a blank screen.
8. **POS is the first remote.** It exists under both options still open in A4 (five remotes, or pos plus
   backoffice), so it is safe to build before A4 is decided.

## Not decided here, and not assumed

| Item | Where it stays open |
| --- | --- |
| B1 GST registration structure | `document_series.scope_tax_registration_id` exists; nothing depends on the answer yet |
| Invoice and document number format, length and reset rule (A11 detail) | `format_pattern` has no seeded value. The `BusinessCalendar.financialYearKey` helper only formats a period label such as `2026-27` from the legal entity's start month |
| B5 accounting package | No finance tables yet |
| A2 (HTTP Interface clients), A3, A4, A5, A8, A10, A12 | Still open in the Phase 2 decision record. A2 and A3 are used because the Phase 4 brief names them; nothing here would need rework if A4, A5, A8, A10 or A12 change |
| Kafka hosting (A6) | Kafka is not in Compose yet; it arrives with the outbox relay |
| `document_series` uniqueness | Phase 3 defines no unique key on series scope; one is not added until the numbering rules are confirmed |

## Phase 3 review Low issues

| ID | Status |
| --- | --- |
| L5 | Done in the Phase 3 design (V2__organisation) |
| L6 | Done here for the technical tables; each later business migration adds its own grants file |
| L1, L2, L3, L4, L7, L8, L9, L10 | Belong to tables that do not exist yet. Each is applied in the migration that creates its table (ledger: L1, L3, L4; purchase: L2, L10; master data: L7; POS: L8, L9) |

## Consequences

- Every later slice adds a V2+ migration, its grants callback, entities and APIs on top of a schema whose
  permissions are already enforced and tested.
- The runtime user can read `flyway_schema_history` (so operators and tests can see which migrations
  applied) but cannot write to it.
- Docker image builds run Maven and npm inside the build stage. CI runs the tests, because the
  integration tests need Docker.
