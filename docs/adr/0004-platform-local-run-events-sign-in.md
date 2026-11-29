# ADR 0004: Platform for a local end-to-end run: external config, events, numbering and sign-in

- Status: proposed (implemented, awaiting review before merge)
- Date: 2026-11-28
- Inputs: Phase 2 decisions A5 (identity), A6 (outbox and Kafka), A7 (schema per service), A11 (document
  numbers); Phase 3 Section 2 (technical tables) and Section 3.1 (access); platform plan L1 to L3.

## Context

The priority is a complete ERP that runs end to end on one PC: the Angular dev server, the four Spring Boot
services started locally and a separate MySQL 8.4 server. Tomcat packaging comes last (L14). The services
already had the outbox writer, the technical tables and an OIDC resource-server chain, but nothing published
events, nothing issued tokens and every setting had to be an environment variable.

## Decisions

| # | Decision | How it is built |
| --- | --- | --- |
| P1 | Settings outside the repository | Each service imports `optional:file:${ERP_CONFIG_DIR:D:/erp-config}/<service>.properties`. Templates are in `Java/config-examples`; no real credential is committed. |
| P2 | Event transport is a setting | `erp.events.transport`: `http` posts each event to every other service's `/internal/events/v1` with a shared token (no broker on a single PC); `kafka` uses an idempotent producer, topic `<eventType>.v<version>`, manual commits and a `<topic>.dlq` after 5 failures (A6). `none` keeps events in the outbox. |
| P3 | Relay | One relay per service through `outbox_relay_lease` with a fencing token (M9). Rows are published in creation order; a failure stops the batch and is retried with the same event id. Published rows move to `outbox_event_archive` after 30 days and are never deleted outright (M10). |
| P4 | Consumers | `EventHandler` beans run inside a transaction that first inserts `processed_event (event_id, consumer)`; a repeat is skipped. Unknown event types are acknowledged and ignored. |
| P5 | Idempotency-Key | `IdempotencyService` stores the key, the request hash and the response in the business transaction; a retry gets the first response, a reused key with another body gets 422. |
| P6 | Document numbers | `DocumentNumbers` allocates gap-free numbers per series and period with `SELECT ... FOR UPDATE`. **[PENDING-P3]** Until formats are approved, a missing series is created with the configurable pattern `{TYPE}/{LOC}/{FY}/{SEQ:5}` and an April financial-year reset; editing the series row changes later numbers. |
| P7 | Sign-in | master-data-service issues RS256 tokens itself (`POST /api/master-data/v1/auth/login`) and publishes OIDC discovery and JWKS under `/auth`. Every service, including master-data, validates tokens through discovery exactly as with an external provider, so switching to Keycloak or another IdP later only changes `ERP_OIDC_ISSUER_URI`. The key is a JWK file next to the external config, created on first start. |
| P8 | Access tables | `V4__access`: `access_role`, `access_role_permission`, `app_user`, `app_user_role`, `app_user_location`. Passwords are bcrypt (cost 12); 5 wrong passwords lock an account for 15 minutes; unknown users and wrong passwords get the same answer. |
| P9 | Starting roles (provisional) | ADMIN (super role: every permission, including later ones), STORE_MANAGER, CASHIER, PURCHASE_OFFICER, WAREHOUSE, ACCOUNTANT, PRODUCTION. Edit them on the Roles screen. The full permission list is `PermissionCatalog`. |
| P10 | Location scope | Tokens carry `allLocations` or a `locations` list. Services check it for location-bound work (POS, receipts, transfers) with `CurrentActor.requireLocation`. Permission changes apply at the next sign-in. |
| P11 | First user | When no user exists and `ERP_BOOTSTRAP_ADMIN_PASSWORD` is set, user `admin` is created with the ADMIN role and must change the password at first sign-in. |

## Consequences

- No Keycloak, Kafka or Docker is needed for a local run. Kafka stays the transport for shared environments.
- The shared event token and the signing key are the two secrets added; both live only in the config folder.
- `/internal/events/v1` is not routed by the dev proxy or the gateway (they route `/api/**` only).
