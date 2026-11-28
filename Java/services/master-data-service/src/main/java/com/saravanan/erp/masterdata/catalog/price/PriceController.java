package com.saravanan.erp.masterdata.catalog.price;

import static com.saravanan.erp.platform.security.PermissionCatalog.CATALOG_PRICE_MANAGE;

import com.saravanan.erp.masterdata.catalog.price.PriceService.Price;
import com.saravanan.erp.masterdata.catalog.price.PriceService.PriceListRow;
import com.saravanan.erp.masterdata.support.PageResponse;
import com.saravanan.erp.platform.security.CurrentActor;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/master-data/v1/prices")
public class PriceController {

    private final PriceService service;

    public PriceController(PriceService service) {
        this.service = service;
    }

    public record PriceEntry(@NotNull UUID variantId, UUID locationId,
                             @NotNull @DecimalMin(value = "0.01") @Digits(integer = 16, fraction = 2) BigDecimal price,
                             @NotNull LocalDate effectiveFrom) {
    }

    public record SetPricesRequest(@NotEmpty @Size(max = 500) List<@Valid PriceEntry> prices) {
    }

    /** The price list as on a date: one row per variant with the all-locations and the location price. */
    @GetMapping
    public PageResponse<PriceListRow> priceList(@RequestParam(required = false) UUID locationId,
                                                @RequestParam(required = false) @Size(max = 50) String q,
                                                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate on,
                                                @RequestParam(defaultValue = "0") @Min(0) int page,
                                                @RequestParam(defaultValue = "50") @Min(1) @Max(200) int size) {
        return service.priceList(locationId, q, on, page, size);
    }

    @GetMapping("/history")
    public List<Price> history(@RequestParam UUID variantId) {
        return service.history(variantId);
    }

    /** Adds price rows in one transaction; all or none are saved. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('" + CATALOG_PRICE_MANAGE + "')")
    public List<Price> set(@Valid @RequestBody SetPricesRequest request) {
        return service.set(request.prices(), CurrentActor.id());
    }
}
