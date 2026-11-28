-- The line or unit of the source document a stock unit came from (for a GRN, the purchase grn_line_unit id),
-- so a later purchase return can name the roll or piece it sends back.
ALTER TABLE stock_unit
    ADD COLUMN source_ref BINARY(16) NULL AFTER source_id,
    ADD INDEX ix_stock_unit_source_ref (source_ref);
