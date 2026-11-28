# ADR 0002: Organisation and locations (Phase 4, slice 1)

- Status: proposed in the slice 1 pull request
- Date: 2026-11-28
- Inputs: [Phase 3 data design, Revision 2](https://claude.ai/artifact/469RCZVZfYEbU5oceTwn7g), Sections 1, 2, 3.1 and 9.1;
  [Phase 2 architecture](https://claude.ai/artifact/PzbdGjWRwjUwvwGpucYv7o), Sections 2, 5 and 8.6;
  [slice plan](https://claude.ai/artifact/K6d8RtYjFWpT44nzbe9kdP)

## Scope

`legal_entity`, `tax_registration` ([UNRESOLVED-GST], structure only) and `location` in `master_data`, with
their REST API, audit rows, the `org.location.changed.v1` outbox event and runtime grants. No frontend: the
screens wait for A4 (which remote holds masters) and a login flow.

## Decisions taken in this slice

1. **Migration plan.** `V2__organisation` creates only the three tables above. `transfer_route` arrives with
   the transfer slice and `document_series_definition` with the numbering slice, each in its own script.
   This is a change to Phase 3, Section 9.1. L5's intent is unchanged: the table exists in a script before
   anything uses it.
2. **Sub-locations (H5).** Every stock-holding site gets `QUARANTINE-{code}`, `DAMAGED-{code}` and
   `TRANSIT-{code}` in the same transaction. A generated column plus a unique key makes the database itself
   refuse a second active sub-location of one type under a site. Sub-locations copy their site's legal
   entity, tax registration, state code, name and activation state, and are read-only through the API.
3. **Stock holding can be turned on, never off.** master-data cannot see stock (A7), so switching it off
   could hide stock that still exists. Deactivating a site is the supported path. A zero-stock check on
   deactivation needs inventory data and arrives with the inventory slice.
4. **Immutable fields.** Codes, PAN, financial-year start month, base currency (INR only, by CHECK), GSTIN,
   location type, parent and legal entity never change after creation.
5. **Security (A5 still open).** The user chose generic OpenID Connect tokens. Services validate the JWT
   signature against the issuer's JWKS and check its issuer, audience (`erp-api`), expiry and that the
   subject is a UUID. With no issuer configured, every API call is 401.
   - Reads need any valid token.
   - Writes need `org.legal-entity.manage`, `org.tax-registration.manage` or `org.location.manage` in the
     token's `permissions` claim. The claim name is configurable.
   - Phase 2 puts roles in the token and maps them to permissions in master-data. That mapping arrives
     with the access tables (V3), and only the claim source changes then.
6. **Concurrency.** Every update needs `If-Match` with the ETag from the last read, which is the row version.
   A missing tag returns 428 and a stale one 412.
   - Duplicate codes from parallel creates are caught by the unique key and return 409 `CODE_TAKEN`.
   - Creating a location or registration reads its legal entity under a shared lock, and deactivating the
     entity takes an exclusive one. Neither can interleave with the other.
7. **Events.** Every location row created or changed writes one `org.location.changed.v1` outbox row in the
   same transaction. The row carries the full state and the row version, and its key is the site id, so a
   site and its sub-locations stay in order. Legal entities and tax registrations publish no events,
   because none are in the approved Phase 2 event list. The relay that publishes outbox rows comes with
   Kafka (A6).
8. **Errors** are RFC 9457 Problem Details with a stable `code`, from a shared handler in `platform-core`.

## Not decided here, and not assumed

| Item | Where it stays open |
| --- | --- |
| GSTIN structure, state prefix and checksum | Only 15 upper-case letters or digits are checked |
| Registration types | `registration_type` is a free upper-case token with no value list |
| Location state versus registration state | No rule ties them together |
| Valid state codes | Two digits are checked. The list of codes comes with the V9 reference seed |
| Location scope on reads | Every authenticated user can read the location master. Scoped business data comes with the documents that need it |

## Interpretations to confirm in review

1. Sites have no parent.
2. Every stock-holding site gets all three sub-locations.
3. PAN is required.
4. The state code is the two-digit GST code.
5. A site address is required, with the shape `{line1, line2?, city, pincode}`.
