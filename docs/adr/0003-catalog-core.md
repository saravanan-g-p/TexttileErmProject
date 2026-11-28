# ADR 0003: Catalog core (Phase 4, slice 2)

- Status: proposed (implemented, awaiting review before merge)
- Date: 2026-11-28
- Inputs: Phase 3 data design, Revision 2, Section 3.2; Phase 2 architecture, Sections 2, 5 and 8.6; slice 2
  plan, Revision 2 (final approval 2026-11-28); [ADR 0002](0002-organisation-and-locations.md)

## Scope

Units of measure, categories, brands, products, variants, variant barcodes and unit conversions in
`master_data`, with their REST API, audit rows, the `catalog.variant.changed.v1` outbox event and runtime
grants. No ledger rows, no inventory tables and no frontend.

Out of scope: HSN codes and tax rules (D3), pricing, vendors, payment methods, the policy config, the access
tables, and roll, piece and lot barcodes (inventory-sales).

## Approved decisions

| # | Decision | How it is built |
| --- | --- | --- |
| D1 | Slice order: catalog, then outbox relay and Kafka, then ledger core | This slice only writes outbox rows |
| D2 | `V3__catalog_core`, numbered in delivery order | Flyway history on main and every branch held only V1 and V2; an integration test asserts V1, V2, V3 |
| D3 | HSN out | No `hsn_code` table, no `product.hsn_code_id` |
| D4 | Tracking mode and stock unit immutable | `updatable = false` columns; a PUT that sends a different value gets 409 |
| D5 | Seed MTR (3 decimals), PCS, ROLL, BDL (0); read-only | Seeded by V3 with fixed ids; the runtime user has SELECT only on `uom` |
| D6 | VARIANT barcodes are EAN-13 starting 21; 22 reserved for stock-unit labels; VENDOR barcodes entered | `Ean13` and `BarcodeCounter`; a CHECK keeps both ranges in the database |
| D7 | The variant event carries the full state; one event per variant on a product change; no category or brand events | `VariantChangedEvent`, `VariantEvents` |
| D8 | MRP optional | `variant.mrp` NULL allowed, CHECK above zero when set |

D6 was confirmed for a Citizen CL-E321 label printer and a Zebra Symbol LS2208 scanner, both of which handle
EAN-13 and Code 128. It was approved on the condition that no existing label uses the 21 or 22 ranges. The
system enforces this for codes entered from now on: a vendor code of 13 digits starting 21 or 22 is refused.
Labels already printed outside the system cannot be checked from here.

## Interpretations (approved)

1. Tracking mode and stock unit never change (D4).
2. Deactivating a product leaves its variants' flags alone. Consumers treat a variant as active only when both
   the variant and its product are active. Reactivating the product restores the earlier state exactly.
3. A category or brand with active products cannot be deactivated (409 `HAS_ACTIVE_PRODUCTS`). A category with
   active child categories cannot either (409 `HAS_ACTIVE_CHILDREN`).
4. A product needs an active category. Its brand is optional, but a brand supplied on create, or changed on
   update, must be active. Both refusals are 409 (`CATEGORY_INACTIVE`, `BRAND_INACTIVE`), as slice 1 does for
   `LEGAL_ENTITY_INACTIVE`. Removing the brand is allowed. New variants need an active product.
5. Categories can move, with at most five levels and no cycles (422 `CATEGORY_CYCLE`, `CATEGORY_TOO_DEEP`).
6. A sales or purchase unit other than the stock unit needs a conversion from it to the stock unit in effect
   on the business date (IST) it is set (422 `UOM_CONVERSION_MISSING`). A stored unit is not re-checked.
7. At most 500 variants per product (409 `VARIANT_LIMIT_REACHED`), which bounds the event fan-out.
8. Size and colour are free upper-case tokens. The SKU is `{product}-{colour}-{size}` without empty parts when
   none is given; a derived SKU over 40 characters is refused (422 `SKU_TOO_LONG`) and the caller supplies one.

## Implementation choices to review

These follow from the approved plan but were not spelled out in it.

1. **Barcode counter table.** Issued numbers come from `barcode_counter` (one row per prefix, locked with
   `SELECT ... FOR UPDATE` in the issuing transaction), not from `document_series`. Document numbering is still
   open on invoice rules, and barcode numbers have no period or format to configure. A rolled-back issue
   releases its number, so issued codes have no gaps from failures.
2. **Vendor check digit.** A vendor code that is all digits and 12, 13 or 14 long (UPC-A, EAN-13, GTIN-14) must
   have a valid GS1 check digit (422 `BARCODE_CHECK_DIGIT_INVALID`). This catches typing mistakes. Other vendor
   codes (Code 128 text, internal numbers of other lengths) are accepted as they are. It is one method in
   `BarcodeService` and can be removed if real vendor labels fail it.
3. **20 active barcodes per variant** (409 `BARCODE_LIMIT_REACHED`), so the event stays small.
4. **Immutable-field 409s.** PUT /products accepts `itemType`, `trackingMode` and `stockUom` so a client can send
   back what it read. A different value is 409 `ITEM_TYPE_IMMUTABLE`, `TRACKING_MODE_IMMUTABLE` or
   `STOCK_UOM_IMMUTABLE`. Item type is not in the plan's editable field list, so it is treated as fixed.
5. **Duplicate size and colour** within a product is 409 `VARIANT_EXISTS`. The plan names `SKU_TAKEN` for
   duplicate SKUs; a duplicate pair with a different, caller-supplied SKU needed its own code.
6. **No barcode reactivation.** `POST /barcodes/{code}:activate` exists only to answer 409 `BARCODE_RETIRED`
   for a deactivated code, so a client gets a clear reason rather than a missing route.
7. **Vendor code characters.** Letters (either case), digits, dot, hyphen and underscore, up to 30. Characters
   that would break a URL path or the `:deactivate` suffix are excluded.
8. **Conversions** default to today's business date when `effectiveFrom` is omitted. Any date is accepted;
   a duplicate product, from, to and date is 409 `CONVERSION_EXISTS`.

## Event: `catalog.variant.changed.v1`

Topic `catalog.variant.changed.v1`, key = variant id, aggregate type `variant`. Envelope as in ADR 0002.

```json
{
  "variant": { "id", "sku", "sizeCode", "colourCode", "attributes", "mrp", "active", "version", "barcodes": [] },
  "product": { "id", "code", "name", "itemType", "trackingMode", "stockUom", "salesUom", "purchaseUom",
               "saleable", "purchasable", "manufactured", "active", "version",
               "categoryId", "categoryCode", "brandId", "brandCode" }
}
```

- Consumers keep the variant part by `variant.version` and the product part by `product.version`, and ignore
  a part older than the one they hold. This keeps events of concurrent product and variant changes safe.
- A barcode change locks the variant with `PESSIMISTIC_FORCE_INCREMENT`, so the variant version (and the
  ETag) moves even though no variant column changed.
- Written for: a variant create or change, a barcode change (one event), and any product change (one event per
  variant). Not written for category or brand changes: codes never change, and names are not in the event.

## Concurrency

- Product create, product activation and a product's category or brand change take a shared lock on the
  category and brand. Their deactivation takes an exclusive lock, so the active-products check cannot miss a
  product being added.
- Adding variants and changing a product's status lock the product row, so the 500 limit is counted safely.
- A category move locks the category and every ancestor of its new parent, so two concurrent moves cannot
  together form a cycle. If two moves deadlock, MySQL aborts one of them.
- Duplicate codes, SKUs, size and colour pairs and barcodes are refused by a pre-check and, for races, by the
  unique key, which is translated to the same 409.

## Database guarantees

- CHECKs: unit decimals 0 to 3, tracking mode and item type values, at least one product use, MRP above zero,
  conversion factor above zero and two different units, a category is not its own parent, and the barcode
  ranges (VARIANT codes are exactly `21` plus 11 digits; no VENDOR code is 13 digits starting 21 or 22).
- Size and colour are `''`, never NULL, so the unique key on (product, size, colour) also holds for a variant
  with neither.
- Runtime grants: SELECT on `uom`; SELECT and INSERT on `uom_conversion`; SELECT and UPDATE on
  `barcode_counter`; SELECT, INSERT and UPDATE on the other catalog tables. No DELETE, ALTER or DROP.

## Permissions

`catalog.category.manage`, `catalog.brand.manage`, `catalog.product.manage` (products, variants, conversions)
and `catalog.barcode.manage`. Reads need any valid token. The claim source is as in ADR 0002, decision 5.

## Still open

GST and HSN rules, the PIECE_TRACKING MRP band, which categories are PIECE-tracked, the A5 identity provider,
and what an inactive variant's remaining stock may still do (inventory slice).
