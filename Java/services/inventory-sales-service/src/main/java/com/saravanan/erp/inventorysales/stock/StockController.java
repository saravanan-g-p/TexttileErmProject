package com.saravanan.erp.inventorysales.stock;

import static com.saravanan.erp.platform.security.PermissionCatalog.INVENTORY_VIEW;
import static com.saravanan.erp.platform.security.PermissionCatalog.POS_BILL_CREATE;

import com.saravanan.erp.inventorysales.readmodel.ReadModels;
import com.saravanan.erp.platform.security.CurrentActor;
import com.saravanan.erp.platform.web.ApiException;
import com.saravanan.erp.platform.web.PageResult;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Stock enquiry for the stock screens and the POS scan. Results are limited to the user's locations. */
@RestController
@RequestMapping("/api/inventory-sales/v1")
@PreAuthorize("hasAuthority('" + INVENTORY_VIEW + "')")
public class StockController {

    public static final String UNIT_NOT_FOUND = "STOCK_UNIT_NOT_FOUND";

    private final StockQueries queries;
    private final ReadModels readModels;

    public StockController(StockQueries queries, ReadModels readModels) {
        this.queries = queries;
        this.readModels = readModels;
    }

    @GetMapping("/stock")
    @PreAuthorize("hasAnyAuthority('" + INVENTORY_VIEW + "', '" + POS_BILL_CREATE + "')")
    public PageResult<StockQueries.BalanceRow> balances(@RequestParam(required = false) UUID locationId,
                                                        @RequestParam(required = false) UUID variantId,
                                                        @RequestParam(required = false) String q,
                                                        @RequestParam(defaultValue = "false") boolean includeZero,
                                                        @RequestParam(required = false) Integer page,
                                                        @RequestParam(required = false) Integer size) {
        return queries.balances(locationId, variantId, q, includeZero, CurrentActor.locationScope(), PageResult.page(page),
                PageResult.size(size, 50));
    }

    @GetMapping("/stock/ledger")
    public PageResult<LedgerRow> ledger(@RequestParam(required = false) UUID variantId,
                                        @RequestParam(required = false) UUID locationId,
                                        @RequestParam(required = false) UUID stockUnitId,
                                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                        @RequestParam(required = false) Integer page,
                                        @RequestParam(required = false) Integer size) {
        return queries.ledger(variantId, locationId, stockUnitId, from, to, CurrentActor.locationScope(), PageResult.page(page),
                PageResult.size(size, 50));
    }

    @GetMapping("/stock/valuation")
    public List<StockQueries.ValuationRow> valuation() {
        return queries.valuation();
    }

    @GetMapping("/stock-units/{label}")
    public StockQueries.UnitView unit(@PathVariable String label) {
        return queries.unit(label).orElseThrow(() -> ApiException.notFound(UNIT_NOT_FOUND, "No stock unit with label " + label));
    }

    /** Resolves a scanned code: a stock unit label (22...), a variant barcode or a vendor code. */
    @GetMapping("/scan/{code}")
    @PreAuthorize("hasAnyAuthority('" + INVENTORY_VIEW + "', '" + POS_BILL_CREATE + "')")
    public ScanResult scan(@PathVariable String code) {
        var unit = queries.unit(code);
        if (unit.isPresent()) {
            return new ScanResult("STOCK_UNIT", readModels.variant(unit.get().unit().variantId()), unit.get());
        }
        return readModels.variantByBarcode(code).map(v -> new ScanResult("VARIANT", v, null))
                .orElseThrow(() -> ApiException.notFound("CODE_NOT_FOUND", "Nothing has the code " + code));
    }

    public record ScanResult(String kind, ReadModels.Variant variant, StockQueries.UnitView unit) {
    }
}
