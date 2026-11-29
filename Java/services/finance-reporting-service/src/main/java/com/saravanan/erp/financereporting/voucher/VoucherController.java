package com.saravanan.erp.financereporting.voucher;

import static com.saravanan.erp.platform.security.PermissionCatalog.FINANCE_VIEW;
import static com.saravanan.erp.platform.security.PermissionCatalog.FINANCE_VOUCHER_EXPORT;

import com.saravanan.erp.financereporting.support.DateRange;
import com.saravanan.erp.platform.security.CurrentActor;
import com.saravanan.erp.platform.web.PageResult;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/finance-reporting/v1")
public class VoucherController {

    private static final String VIEW = "hasAnyAuthority('" + FINANCE_VIEW + "', '" + FINANCE_VOUCHER_EXPORT + "')";
    private static final String EXPORT = "hasAuthority('" + FINANCE_VOUCHER_EXPORT + "')";

    public record ExportBody(@NotNull LocalDate fromDate, @NotNull LocalDate toDate, UUID locationId) {
    }

    private final VoucherService vouchers;
    private final Clock clock;

    public VoucherController(VoucherService vouchers, Clock clock) {
        this.vouchers = vouchers;
        this.clock = clock;
    }

    @GetMapping("/vouchers")
    @PreAuthorize(VIEW)
    public PageResult<VoucherService.Voucher> list(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                   @RequestParam(required = false) String type, @RequestParam(required = false) UUID locationId,
                                                   @RequestParam(required = false) Boolean exported,
                                                   @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        DateRange range = DateRange.of(from, to, clock);
        return vouchers.list(range.from(), range.to(), type, locationId, exported, CurrentActor.locationScope(), PageResult.page(page),
                PageResult.size(size, 50));
    }

    /** Exports across all locations, so it needs access to every location. */
    @PostMapping("/voucher-exports")
    @PreAuthorize(EXPORT)
    public ResponseEntity<VoucherService.Batch> export(@Valid @RequestBody ExportBody body) {
        if (body.locationId() != null) {
            CurrentActor.requireLocation(body.locationId());
        } else if (CurrentActor.locationScope() != null) {
            throw new org.springframework.security.access.AccessDeniedException("Exporting all locations needs access to every location");
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(vouchers.export(body.fromDate(), body.toDate(), body.locationId(), CurrentActor.id()));
    }

    @GetMapping("/voucher-exports")
    @PreAuthorize(VIEW)
    public PageResult<VoucherService.Batch> batches(@RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return vouchers.batches(PageResult.page(page), PageResult.size(size, 50));
    }

    @GetMapping("/voucher-exports/{id}")
    @PreAuthorize(VIEW)
    public VoucherService.Batch batch(@PathVariable UUID id) {
        return vouchers.batch(id);
    }

    @GetMapping("/voucher-exports/{id}/file")
    @PreAuthorize(EXPORT)
    public ResponseEntity<byte[]> file(@PathVariable UUID id) {
        VoucherService.Batch batch = vouchers.batch(id);
        if (batch.locationId() != null) {
            CurrentActor.requireLocation(batch.locationId());
        }
        byte[] body = vouchers.csv(id).getBytes(StandardCharsets.UTF_8);
        String name = "vouchers-" + batch.number().replaceAll("[^A-Za-z0-9-]", "_") + ".csv";
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name).build().toString()).body(body);
    }
}
