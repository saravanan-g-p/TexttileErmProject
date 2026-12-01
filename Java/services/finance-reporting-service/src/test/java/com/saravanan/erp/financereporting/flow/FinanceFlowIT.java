package com.saravanan.erp.financereporting.flow;

import static org.assertj.core.api.Assertions.assertThat;

import com.saravanan.erp.platform.events.EventDispatcher;
import com.saravanan.erp.platform.events.EventEnvelope;
import com.saravanan.erp.platform.id.UuidV7;
import com.saravanan.erp.platform.security.PermissionCatalog;
import com.saravanan.erp.platform.test.ApiClient;
import com.saravanan.erp.platform.test.ServiceDatabase;
import com.saravanan.erp.platform.test.TestIdentityProvider;
import com.saravanan.erp.platform.time.BusinessCalendar;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
class FinanceFlowIT {

    private static final int PORT = ApiClient.freePort();
    private static final String BASE = "/api/finance-reporting/v1";
    private static final TestIdentityProvider IDP = TestIdentityProvider.get();

    private final ApiClient api = new ApiClient("http://127.0.0.1:" + PORT);
    private final String admin = IDP.token(UUID.randomUUID(), PermissionCatalog.ALL.toArray(String[]::new));

    @Autowired
    EventDispatcher dispatcher;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ServiceDatabase.register(registry, "finance_reporting");
        TestIdentityProvider.register(registry);
        registry.add("server.port", () -> PORT);
    }

    private final LocalDate today = BusinessCalendar.businessDate(Instant.now());

    @Test
    void payablesFlowFromInvoicesThroughPaymentsToAgeingAndExport() {
        UUID site = location("F" + suffix());
        UUID vendor = UuidV7.generate();
        String vendorCode = "V" + suffix();
        send("partner.vendor.changed", Map.of("vendorId", vendor, "code", vendorCode, "name", "Weaver " + vendorCode, "stateCode", "33",
                "paymentTermsDays", 30, "active", true, "version", 1));
        UUID old = invoice(vendor, vendorCode, site, today.minusDays(40), today.minusDays(10), "10000", "1800", "0", "11800");
        UUID recent = invoice(vendor, vendorCode, site, today, today.plusDays(30), "5000", "0", "0", "5000");
        UUID debitNote = UuidV7.generate();
        send("purchase.debit-note.posted", map("debitNoteId", debitNote, "number", "DN/" + vendorCode + "/1", "vendorId", vendor,
                "vendorCode", vendorCode, "vendorName", "Weaver", "locationId", site, "noteDate", today.toString(), "reasonCode", "PURCHASE_RETURN",
                "invoiceId", old, "amount", 1000, "taxAmount", 0, "total", 1000));

        JsonNode balances = api.expect(200, "GET", BASE + "/vendor-balances?q=" + vendorCode, admin, null);
        JsonNode row = balances.get("items").get(0);
        assertThat(row.get("balance").decimalValue()).isEqualByComparingTo("15800");
        assertThat(row.get("overdue").decimalValue()).isEqualByComparingTo("10800");

        // An unallocated payment clears the oldest due invoice first.
        Map<String, Object> body = map("vendorId", vendor, "locationId", site, "methodCode", "BANK_TRANSFER", "reference", "NEFT123",
                "amount", 12000);
        JsonNode payment = api.expect(201, "POST", BASE + "/vendor-payments", admin, body, Map.of("Idempotency-Key", "pay-" + vendorCode));
        assertThat(payment.get("number").asString()).startsWith("PAY/");
        assertThat(payment.get("unallocatedAmount").decimalValue()).isEqualByComparingTo("0");
        assertThat(payment.get("allocations")).hasSize(2);
        JsonNode again = api.expect(201, "POST", BASE + "/vendor-payments", admin, body, Map.of("Idempotency-Key", "pay-" + vendorCode));
        assertThat(again.get("id").asString()).isEqualTo(payment.get("id").asString());

        JsonNode open = api.expect(200, "GET", BASE + "/vendors/" + vendor + "/open-invoices", admin, null);
        assertThat(open).hasSize(1);
        assertThat(open.get(0).get("invoiceId").asString()).isEqualTo(recent.toString());
        assertThat(open.get(0).get("outstanding").decimalValue()).isEqualByComparingTo("3800");

        JsonNode ledger = api.expect(200, "GET", BASE + "/vendors/" + vendor + "/ledger?from=" + today.minusDays(60) + "&to=" + today, admin, null);
        assertThat(ledger.get("entries")).hasSize(4);
        assertThat(ledger.get("closingBalance").decimalValue()).isEqualByComparingTo("3800");

        JsonNode ageing = api.expect(200, "GET", BASE + "/reports/vendor-ageing?vendorId=" + vendor, admin, null);
        assertThat(ageing.get("vendors").get(0).get("notDue").decimalValue()).isEqualByComparingTo("3800");
        assertThat(ageing.get("vendors").get(0).get("net").decimalValue()).isEqualByComparingTo("3800");

        // Allocating more than is outstanding is refused, and an over-payment stays on account.
        api.expect(422, "POST", BASE + "/vendor-payments", admin, map("vendorId", vendor, "locationId", site, "methodCode", "CASH",
                "amount", 5000, "allocations", List.of(Map.of("invoiceId", recent, "amount", 4000))), Map.of("Idempotency-Key", "over-" + vendorCode));

        // Cancelling the payment reopens what it settled and posts a reversal.
        String id = payment.get("id").asString();
        api.expect(428, "POST", BASE + "/vendor-payments/" + id + ":cancel", admin, Map.of("reason", "Bounced"));
        JsonNode cancelled = api.expect(200, "POST", BASE + "/vendor-payments/" + id + ":cancel", admin, Map.of("reason", "Bounced"),
                Map.of("If-Match", "\"0\""));
        assertThat(cancelled.get("status").asString()).isEqualTo("CANCELLED");
        assertThat(cancelled.get("allocations")).isEmpty();
        row = api.expect(200, "GET", BASE + "/vendor-balances?q=" + vendorCode, admin, null).get("items").get(0);
        assertThat(row.get("balance").decimalValue()).isEqualByComparingTo("15800");
        assertThat(api.expect(200, "GET", BASE + "/vendors/" + vendor + "/open-invoices", admin, null)).hasSize(2);

        // An advance stays on account and is used when the next invoice arrives.
        JsonNode advance = api.expect(201, "POST", BASE + "/vendor-payments", admin, map("vendorId", vendor, "locationId", site,
                "methodCode", "CASH", "amount", 20000), Map.of("Idempotency-Key", "adv-" + vendorCode));
        assertThat(advance.get("unallocatedAmount").decimalValue()).isEqualByComparingTo("4200");
        invoice(vendor, vendorCode, site, today, today.plusDays(30), "3000", "0", "0", "3000");
        JsonNode applied = api.expect(200, "GET", BASE + "/vendor-payments/" + advance.get("id").asString(), admin, null);
        assertThat(applied.get("unallocatedAmount").decimalValue()).isEqualByComparingTo("1200");
        JsonNode aged = api.expect(200, "GET", BASE + "/reports/vendor-ageing?vendorId=" + vendor, admin, null).get("vendors").get(0);
        assertThat(aged.get("onAccount").decimalValue()).isEqualByComparingTo("1200");
        assertThat(aged.get("net").decimalValue()).isEqualByComparingTo("-1200");

        // Every document has one balanced voucher; export locks them to a batch once.
        JsonNode vouchers = api.expect(200, "GET", BASE + "/vouchers?locationId=" + site + "&from=" + today.minusDays(60) + "&to=" + today
                + "&size=100", admin, null);
        assertThat(vouchers.get("totalItems").asLong()).isEqualTo(7);
        for (JsonNode v : vouchers.get("items")) {
            BigDecimal debit = BigDecimal.ZERO;
            BigDecimal credit = BigDecimal.ZERO;
            for (JsonNode l : v.get("lines")) {
                debit = debit.add(l.get("debit").decimalValue());
                credit = credit.add(l.get("credit").decimalValue());
            }
            assertThat(debit).as(v.get("voucherType").asString()).isEqualByComparingTo(credit);
        }
        JsonNode batch = api.expect(201, "POST", BASE + "/voucher-exports", admin, Map.of("fromDate", today.minusDays(60).toString(),
                "toDate", today.toString(), "locationId", site));
        assertThat(batch.get("voucherCount").asInt()).isEqualTo(7);
        ApiClient.Response file = api.send("GET", BASE + "/voucher-exports/" + batch.get("id").asString() + "/file", admin, null);
        assertThat(file.status()).isEqualTo(200);
        assertThat(file.body()).startsWith("batch,voucher_type").contains("SUNDRY_CREDITORS," + vendorCode).contains("PAYMENT_REVERSAL");
        api.expect(422, "POST", BASE + "/voucher-exports", admin, Map.of("fromDate", today.minusDays(60).toString(), "toDate", today.toString(),
                "locationId", site));

        JsonNode register = api.expect(200, "GET", BASE + "/reports/purchase-register?vendorId=" + vendor + "&from=" + today.minusDays(60), admin, null);
        assertThat(register).hasSize(4);
    }

    @Test
    void salesRegisterReceiptsAndDayCloseFromPosEvents() {
        UUID site = location("S" + suffix());
        UUID other = location("O" + suffix());
        UUID bill1 = UuidV7.generate();
        UUID bill2 = UuidV7.generate();
        send("sales.bill.finalized", bill(bill1, "BILL/1/" + site, site, "1100", "100", "0", "1000", "600",
                List.of(Map.of("methodCode", "UPI", "amount", 300, "reference", "UTR1"), Map.of("methodCode", "CASH", "amount", 800))));
        send("sales.bill.finalized", bill(bill2, "BILL/2/" + site, site, "500", "0", "0", "500", "300",
                List.of(Map.of("methodCode", "CASH", "amount", 500))));
        send("sales.bill.cancelled", map("billId", bill2, "number", "BILL/2/" + site, "locationId", site, "businessDate", today.toString(),
                "total", 500, "payments", List.of(Map.of("methodCode", "CASH", "amount", 500))));
        send("sales.return.posted", map("returnId", UuidV7.generate(), "number", "SRN/1/" + site, "billId", bill1, "locationId", site,
                "businessDate", today.toString(), "refundMode", "CREDIT_NOTE", "amount", 200, "costValue", 120, "creditNoteId", UuidV7.generate()));
        send("sales.day.closed", map("locationId", site, "businessDate", today.toString(), "status", "CLOSED", "billCount", 1,
                "cancelledCount", 1, "grossSales", 1100, "discounts", 100, "roundOff", 0, "netSales", 1000, "costOfSales", 600, "returnCount", 1,
                "returns", 200, "cashRefunds", 0, "creditNotesIssued", 200, "payments", List.of(), "cashInHand", 700,
                "closedAt", Instant.now().toString()));
        send("mfg.order.completed", map("orderId", UuidV7.generate(), "number", "MO/1/" + site, "locationId", site,
                "outputVariantId", UuidV7.generate(), "quantity", 4, "materialCost", 1308, "labourCost", 300, "unitCost", 402,
                "businessDate", today.toString()));

        JsonNode summary = api.expect(200, "GET", BASE + "/reports/sales-summary?locationId=" + site, admin, null);
        JsonNode day = summary.get("days").get(0);
        assertThat(day.get("bills").asLong()).isEqualTo(2);
        assertThat(day.get("cancelled").asLong()).isEqualTo(1);
        assertThat(day.get("netSales").decimalValue()).isEqualByComparingTo("800");
        assertThat(day.get("costOfSales").decimalValue()).isEqualByComparingTo("480");
        assertThat(day.get("grossMargin").decimalValue()).isEqualByComparingTo("320");

        JsonNode receipts = api.expect(200, "GET", BASE + "/reports/receipts?locationId=" + site, admin, null);
        Map<String, BigDecimal> net = new HashMap<>();
        receipts.forEach(r -> net.put(r.get("methodCode").asString(), r.get("net").decimalValue()));
        assertThat(net.get("CASH")).isEqualByComparingTo("700");
        assertThat(net.get("UPI")).isEqualByComparingTo("300");

        JsonNode closes = api.expect(200, "GET", BASE + "/reports/day-closes?locationId=" + site, admin, null);
        assertThat(closes.get(0).get("matches").asBoolean()).isTrue();
        assertThat(api.expect(200, "GET", BASE + "/reports/production?locationId=" + site, admin, null)).hasSize(1);
        assertThat(api.expect(200, "GET", BASE + "/reports/sales-register?locationId=" + site, admin, null)).hasSize(4);

        JsonNode vouchers = api.expect(200, "GET", BASE + "/vouchers?locationId=" + site, admin, null);
        assertThat(vouchers.get("totalItems").asLong()).isEqualTo(4);
        JsonNode sales = vouchers.get("items").get(0);
        assertThat(sales.get("voucherType").asString()).isEqualTo("SALES");
        assertThat(sales.get("amount").decimalValue()).isEqualByComparingTo("1000");

        // A user of another location sees none of this site's figures and cannot ask for it.
        String outsider = IDP.tokenForLocations(UUID.randomUUID(), List.of(other), PermissionCatalog.REPORT_VIEW, PermissionCatalog.FINANCE_VIEW);
        assertThat(api.send("GET", BASE + "/reports/sales-summary?locationId=" + site, outsider, null).status()).isEqualTo(403);
        assertThat(api.expect(200, "GET", BASE + "/reports/sales-summary", outsider, null).get("days")).isEmpty();
        assertThat(api.expect(200, "GET", BASE + "/vouchers", outsider, null).get("totalItems").asLong()).isZero();
        String cashier = IDP.token(UUID.randomUUID(), PermissionCatalog.POS_BILL_CREATE);
        assertThat(api.send("GET", BASE + "/reports/sales-summary", cashier, null).status()).isEqualTo(403);
    }

    private UUID invoice(UUID vendor, String vendorCode, UUID site, LocalDate date, LocalDate due, String taxable, String tax, String other,
                         String total) {
        UUID id = UuidV7.generate();
        send("purchase.invoice.posted", map("invoiceId", id, "number", "PINV/" + vendorCode + "/" + id.toString().substring(28), "vendorId", vendor,
                "vendorCode", vendorCode, "vendorName", "Weaver", "locationId", site, "vendorInvoiceNo", "VI-" + id.toString().substring(28),
                "invoiceDate", date.toString(), "dueDate", due.toString(), "taxableAmount", new BigDecimal(taxable), "taxAmount", new BigDecimal(tax),
                "otherCharges", new BigDecimal(other), "total", new BigDecimal(total)));
        return id;
    }

    private Map<String, Object> bill(UUID id, String number, UUID site, String gross, String discount, String round, String total, String cost,
                                     List<Map<String, Object>> payments) {
        return map("billId", id, "number", number, "locationId", site, "businessDate", today.toString(), "grossAmount", new BigDecimal(gross),
                "discountAmount", new BigDecimal(discount), "roundOff", new BigDecimal(round), "total", new BigDecimal(total),
                "costValue", new BigDecimal(cost), "payments", payments);
    }

    private UUID location(String code) {
        UUID id = UuidV7.generate();
        send("org.location.changed", map("locationId", id, "code", code, "name", "Site " + code, "locationType", "STORE",
                "siteLocationId", id, "stockHolding", true, "active", true, "version", 1));
        return id;
    }

    private void send(String type, Map<String, ?> data) {
        dispatcher.dispatch(new EventEnvelope(UuidV7.generate(), type, 1, Instant.now(), "test", null, ApiClient.JSON.valueToTree(data)));
    }

    private static Map<String, Object> map(Object... pairs) {
        Map<String, Object> out = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            out.put((String) pairs[i], pairs[i + 1]);
        }
        return out;
    }

    private static String suffix() {
        return Long.toString(System.nanoTime() % 1_000_000_000L, 36).toUpperCase();
    }
}
