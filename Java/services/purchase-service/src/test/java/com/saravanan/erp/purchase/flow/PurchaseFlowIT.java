package com.saravanan.erp.purchase.flow;

import static org.assertj.core.api.Assertions.assertThat;

import com.saravanan.erp.platform.events.EventDispatcher;
import com.saravanan.erp.platform.events.EventEnvelope;
import com.saravanan.erp.platform.id.UuidV7;
import com.saravanan.erp.platform.persistence.Sql;
import com.saravanan.erp.platform.security.PermissionCatalog;
import com.saravanan.erp.platform.test.ApiClient;
import com.saravanan.erp.platform.test.ServiceDatabase;
import com.saravanan.erp.platform.test.TestIdentityProvider;
import com.saravanan.erp.purchase.grn.GrnService;
import com.saravanan.erp.purchase.invoice.InvoiceService;
import com.saravanan.erp.purchase.returns.PurchaseReturnService;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
class PurchaseFlowIT {

    private static final int PORT = ApiClient.freePort();
    private static final String BASE = "/api/purchase/v1";
    private static final TestIdentityProvider IDP = TestIdentityProvider.get();

    private final ApiClient api = new ApiClient("http://127.0.0.1:" + PORT);
    private final String admin = IDP.token(UUID.randomUUID(), PermissionCatalog.ALL.toArray(String[]::new));
    private final String clerk = IDP.token(UUID.randomUUID(), PermissionCatalog.PURCHASE_ORDER_MANAGE, PermissionCatalog.PURCHASE_GRN_POST,
            PermissionCatalog.PURCHASE_QC_RECORD, PermissionCatalog.PURCHASE_INVOICE_MANAGE, PermissionCatalog.PURCHASE_RETURN_MANAGE);

    @Autowired
    EventDispatcher dispatcher;
    @Autowired
    DataSource dataSource;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ServiceDatabase.register(registry, "purchase");
        TestIdentityProvider.register(registry);
        registry.add("server.port", () -> PORT);
    }

    @Test
    void orderReceiveQcReturnAndInvoiceWithThreeWayMatch() {
        UUID vendor = UuidV7.generate();
        UUID site = UuidV7.generate();
        UUID shirt = UuidV7.generate();
        UUID silk = UuidV7.generate();
        String code = "B" + ThreadLocalRandom.current().nextInt(1_000_000);
        send("partner.vendor.changed", Map.of("vendorId", vendor, "code", "V" + code, "name", "Kanchi Silks", "paymentTermsDays", 45,
                "active", true, "version", 0));
        Map<String, Object> location = new HashMap<>(Map.of("locationId", site, "code", code, "name", "Branch", "locationType", "BRANCH",
                "siteLocationId", site, "stockHolding", true, "active", true, "version", 0));
        send("org.location.changed", location);
        variant(shirt, "NONE");
        variant(silk, "ROLL");

        JsonNode order = api.expect(201, "POST", BASE + "/purchase-orders", clerk, Map.of("vendorId", vendor, "locationId", site,
                "lines", List.of(Map.of("variantId", shirt, "quantity", 10, "unitPrice", 100), Map.of("variantId", silk, "quantity", 50, "unitPrice", 200))));
        String orderId = order.get("id").asString();
        assertThat(order.get("totalValue").decimalValue()).isEqualByComparingTo("11000");
        assertThat(api.send("POST", BASE + "/purchase-orders/" + orderId + ":approve", admin, null, Map.of("If-Match", "\"0\"")).status()).isEqualTo(409);
        JsonNode submitted = api.expect(200, "POST", BASE + "/purchase-orders/" + orderId + ":submit", clerk, null, Map.of("If-Match", "\"0\""));
        assertThat(submitted.get("number").asString()).startsWith("PO/" + code + "/");
        assertThat(api.send("POST", BASE + "/purchase-orders/" + orderId + ":approve", clerk, null, Map.of("If-Match", "\"1\"")).status()).isEqualTo(403);
        api.expect(200, "POST", BASE + "/purchase-orders/" + orderId + ":approve", admin, null, Map.of("If-Match", "\"1\""));

        String shirtLine = submitted.get("lines").get(0).get("id").asString();
        String silkLine = submitted.get("lines").get(1).get("id").asString();
        JsonNode grn = api.expect(201, "POST", BASE + "/grns", clerk, Map.of("orderId", orderId, "locationId", site, "vendorDocumentNo", "DC-1",
                "freight", 300, "lines", List.of(Map.of("orderLineId", shirtLine, "variantId", shirt, "quantity", 10),
                        Map.of("orderLineId", silkLine, "variantId", silk, "units", List.of(Map.of("quantity", 25), Map.of("quantity", 26, "lotNumber", "L2"))))));
        String grnId = grn.get("id").asString();
        assertThat(api.send("POST", BASE + "/grns/" + grnId + ":post", clerk, null, Map.of("If-Match", "\"0\"")).code()).isEqualTo(GrnService.QC_PENDING);
        JsonNode lines = grn.get("lines");
        String rejectedUnit = lines.get(1).get("units").get(1).get("id").asString();
        api.expect(200, "POST", BASE + "/grns/" + grnId + ":record-qc", clerk, Map.of("lines", List.of(
                Map.of("lineId", lines.get(0).get("id").asString(), "rejectedQuantity", 2, "rejectionReason", "Stitching"),
                Map.of("lineId", lines.get(1).get("id").asString(), "rejectedUnitIds", List.of(rejectedUnit)))), Map.of("If-Match", "\"0\""));
        JsonNode posted = api.expect(200, "POST", BASE + "/grns/" + grnId + ":post", clerk, null, Map.of("If-Match", "\"1\""));
        assertThat(posted.get("number").asString()).startsWith("GRN/" + code + "/");
        // 300 of freight over 5800 of accepted value: every rupee carries 300/5800.
        assertThat(posted.get("lines").get(0).get("landedUnitCost").decimalValue()).isEqualByComparingTo("105.1724");
        assertThat(posted.get("lines").get(1).get("acceptedQuantity").decimalValue()).isEqualByComparingTo("25");
        JsonNode afterGrn = api.expect(200, "GET", BASE + "/purchase-orders/" + orderId, clerk, null);
        assertThat(afterGrn.get("status").asString()).isEqualTo("PARTIALLY_RECEIVED");
        String payload = JdbcClient.create(dataSource).sql("SELECT CAST(payload AS CHAR) FROM outbox_event WHERE aggregate_id = :id AND event_type = 'purchase.grn.posted'")
                .param("id", Sql.id(UUID.fromString(grnId))).query(String.class).single();
        assertThat(payload).contains("\"landedUnitCost\"", "\"unitRef\"", "\"postedBy\"");

        // 8 accepted of 10 ordered: 3 more is above the 5% allowance.
        JsonNode second = api.expect(201, "POST", BASE + "/grns", clerk, Map.of("orderId", orderId, "locationId", site,
                "lines", List.of(Map.of("orderLineId", shirtLine, "variantId", shirt, "quantity", 3))));
        api.expect(200, "POST", BASE + "/grns/" + second.get("id").asString() + ":record-qc", clerk, Map.of("lines", List.of()), Map.of("If-Match", "\"0\""));
        assertThat(api.send("POST", BASE + "/grns/" + second.get("id").asString() + ":post", clerk, null, Map.of("If-Match", "\"1\"")).code())
                .isEqualTo(GrnService.OVER_RECEIPT);

        // Return the QC rejects; a debit note follows.
        assertThat(api.send("POST", BASE + "/purchase-returns", clerk, Map.of("grnId", grnId, "reason", "QC reject", "lines", List.of(
                Map.of("grnLineId", lines.get(0).get("id").asString(), "quantity", 3)))).code()).isEqualTo(PurchaseReturnService.EXCEEDS_REJECTED);
        JsonNode ret = api.expect(201, "POST", BASE + "/purchase-returns", clerk, Map.of("grnId", grnId, "reason", "QC reject", "lines", List.of(
                Map.of("grnLineId", lines.get(0).get("id").asString(), "quantity", 2),
                Map.of("grnLineId", lines.get(1).get("id").asString(), "grnUnitId", rejectedUnit))));
        assertThat(ret.get("totalValue").decimalValue()).isEqualByComparingTo("5400");
        JsonNode note = api.expect(200, "GET", BASE + "/debit-notes/" + ret.get("debitNoteId").asString(), clerk, null);
        assertThat(note.get("total").decimalValue()).isEqualByComparingTo("5400");

        // Invoice: the silk is billed above the received price, so only an approver can post it, with a reason.
        String invoiceNo = "INV-" + code;
        Map<String, Object> invoiceBody = Map.of("vendorId", vendor, "locationId", site, "vendorInvoiceNo", invoiceNo,
                "invoiceDate", LocalDate.now().toString(), "taxAmount", 290, "lines", List.of(
                        Map.of("grnLineId", lines.get(0).get("id").asString(), "quantity", 8, "unitPrice", 100),
                        Map.of("grnLineId", lines.get(1).get("id").asString(), "quantity", 25, "unitPrice", 210)));
        JsonNode invoice = api.expect(201, "POST", BASE + "/invoices", clerk, invoiceBody);
        assertThat(invoice.get("matchStatus").asString()).isEqualTo("MISMATCH");
        assertThat(invoice.get("total").decimalValue()).isEqualByComparingTo("6340");
        assertThat(api.send("POST", BASE + "/invoices", clerk, invoiceBody).code()).isEqualTo(InvoiceService.DUPLICATE);
        String invoiceId = invoice.get("id").asString();
        assertThat(api.send("POST", BASE + "/invoices/" + invoiceId + ":post", clerk, Map.of("overrideReason", "Agreed"), Map.of("If-Match", "\"0\"")).code())
                .isEqualTo(InvoiceService.OVERRIDE_REQUIRED);
        JsonNode postedInvoice = api.expect(200, "POST", BASE + "/invoices/" + invoiceId + ":post", admin, Map.of("overrideReason", "Rate revised"),
                Map.of("If-Match", "\"0\""));
        assertThat(postedInvoice.get("status").asString()).isEqualTo("POSTED");
        assertThat(postedInvoice.get("dueDate").asString()).isEqualTo(LocalDate.now().plusDays(45).toString());
        long requests = JdbcClient.create(dataSource).sql("SELECT COUNT(*) FROM cost_adjustment_request WHERE invoice_id = :id AND difference = 250")
                .param("id", Sql.id(UUID.fromString(invoiceId))).query(Long.class).single();
        assertThat(requests).isEqualTo(1);

        JsonNode extra = api.expect(201, "POST", BASE + "/invoices", clerk, Map.of("vendorId", vendor, "locationId", site, "vendorInvoiceNo", invoiceNo + "B",
                "invoiceDate", LocalDate.now().toString(), "lines", List.of(Map.of("grnLineId", lines.get(0).get("id").asString(), "quantity", 1, "unitPrice", 100))));
        assertThat(extra.get("lines").get(0).get("matchResult").asString()).isEqualTo(InvoiceService.QTY_EXCEEDS_RECEIVED);
        assertThat(api.send("POST", BASE + "/invoices/" + extra.get("id").asString() + ":post", admin, Map.of("overrideReason", "x"),
                Map.of("If-Match", "\"0\"")).code()).isEqualTo(InvoiceService.QUANTITY_EXCEEDS);
    }

    private void variant(UUID id, String tracking) {
        Map<String, Object> variant = new HashMap<>(Map.of("id", id, "sku", "SKU" + ThreadLocalRandom.current().nextInt(10_000_000),
                "active", true, "version", 0));
        Map<String, Object> product = new HashMap<>(Map.of("id", UuidV7.generate(), "code", "P" + id.toString().substring(28),
                "name", "Item " + tracking, "trackingMode", tracking, "stockUom", "ROLL".equals(tracking) ? "MTR" : "PCS",
                "purchasable", true, "active", true, "version", 0));
        send("catalog.variant.changed", Map.of("variant", variant, "product", product));
    }

    private void send(String type, Object data) {
        dispatcher.dispatch(new EventEnvelope(UuidV7.generate(), type, 1, Instant.now(), "master-data-service", null, ApiClient.JSON.valueToTree(data)));
    }
}
