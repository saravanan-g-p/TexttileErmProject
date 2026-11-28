package com.saravanan.erp.financereporting.report;

import static com.saravanan.erp.platform.security.PermissionCatalog.FINANCE_VIEW;
import static com.saravanan.erp.platform.security.PermissionCatalog.REPORT_VIEW;

import com.saravanan.erp.financereporting.payable.PayablesQueries;
import com.saravanan.erp.financereporting.support.DateRange;
import com.saravanan.erp.platform.security.CurrentActor;
import com.saravanan.erp.platform.time.BusinessCalendar;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/finance-reporting/v1/reports")
@PreAuthorize("hasAnyAuthority('" + REPORT_VIEW + "', '" + FINANCE_VIEW + "')")
public class ReportController {

    private final ReportQueries reports;
    private final PayablesQueries payables;
    private final Clock clock;

    public ReportController(ReportQueries reports, PayablesQueries payables, Clock clock) {
        this.reports = reports;
        this.payables = payables;
        this.clock = clock;
    }

    @GetMapping("/sales-summary")
    public ReportQueries.SalesSummary salesSummary(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                   @RequestParam(required = false) UUID locationId) {
        DateRange r = range(from, to, locationId);
        return reports.salesSummary(r.from(), r.to(), locationId, CurrentActor.locationScope());
    }

    @GetMapping("/sales-register")
    public List<ReportQueries.RegisterRow> salesRegister(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                         @RequestParam(required = false) UUID locationId) {
        DateRange r = range(from, to, locationId);
        return reports.salesRegister(r.from(), r.to(), locationId, CurrentActor.locationScope());
    }

    @GetMapping("/receipts")
    public List<ReportQueries.MethodTotal> receipts(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                    @RequestParam(required = false) UUID locationId) {
        DateRange r = range(from, to, locationId);
        return reports.receipts(r.from(), r.to(), locationId, CurrentActor.locationScope());
    }

    @GetMapping("/day-closes")
    public List<ReportQueries.DayClose> dayCloses(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                  @RequestParam(required = false) UUID locationId) {
        DateRange r = range(from, to, locationId);
        return reports.dayCloses(r.from(), r.to(), locationId, CurrentActor.locationScope());
    }

    @GetMapping("/production")
    public List<ReportQueries.ProductionRow> production(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                        @RequestParam(required = false) UUID locationId) {
        DateRange r = range(from, to, locationId);
        return reports.production(r.from(), r.to(), locationId, CurrentActor.locationScope());
    }

    @GetMapping("/purchase-register")
    public List<PayablesQueries.RegisterRow> purchaseRegister(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                              @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                              @RequestParam(required = false) UUID vendorId) {
        DateRange r = DateRange.of(from, to, clock);
        return payables.purchaseRegister(r.from(), r.to(), vendorId, CurrentActor.locationScope());
    }

    @GetMapping("/vendor-ageing")
    public PayablesQueries.Ageing vendorAgeing(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
                                               @RequestParam(required = false) UUID vendorId) {
        LocalDate date = asOf != null ? asOf : BusinessCalendar.businessDate(clock.instant());
        return payables.ageing(date, vendorId, CurrentActor.locationScope());
    }

    private DateRange range(LocalDate from, LocalDate to, UUID locationId) {
        if (locationId != null) {
            CurrentActor.requireLocation(locationId);
        }
        return DateRange.of(from, to, clock);
    }
}
