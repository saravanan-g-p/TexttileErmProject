package com.saravanan.erp.inventorysales.pos;

import static org.assertj.core.api.Assertions.assertThat;

import com.saravanan.erp.inventorysales.readmodel.ReadModels;
import com.saravanan.erp.inventorysales.stock.InventoryFixtures;
import com.saravanan.erp.inventorysales.stock.Movement;
import com.saravanan.erp.inventorysales.stock.MovementType;
import com.saravanan.erp.inventorysales.stock.Posting;
import com.saravanan.erp.inventorysales.stock.StockPosting;
import com.saravanan.erp.inventorysales.stock.StockUnits;
import com.saravanan.erp.platform.events.EventDispatcher;
import com.saravanan.erp.platform.id.UuidV7;
import com.saravanan.erp.platform.idempotency.IdempotencyService;
import com.saravanan.erp.platform.security.PermissionCatalog;
import com.saravanan.erp.platform.test.ApiClient;
import com.saravanan.erp.platform.test.ServiceDatabase;
import com.saravanan.erp.platform.test.TestIdentityProvider;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
class PosApiIT {

    private static final int PORT = ApiClient.freePort();
    private static final String BASE = "/api/inventory-sales/v1";
    private static final TestIdentityProvider IDP = TestIdentityProvider.get();

    private final ApiClient api = new ApiClient("http://127.0.0.1:" + PORT);
    private final String cashier = IDP.token(UUID.randomUUID(), PermissionCatalog.POS_BILL_CREATE, PermissionCatalog.POS_RETURN_CREATE);
    private final String supervisor = IDP.token(UUID.randomUUID(), PermissionCatalog.ALL.toArray(String[]::new));

    @Autowired
    EventDispatcher dispatcher;
    @Autowired
    StockPosting posting;
    @Autowired
    StockUnits units;
    @Autowired
    ReadModels readModels;
    @Autowired
    TransactionTemplate transactions;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ServiceDatabase.register(registry, "inventory_sales");
        TestIdentityProvider.register(registry);
        registry.add("server.port", () -> PORT);
    }

    @Test
    void billReturnCreditNoteCancelAndDayClose() {
        InventoryFixtures fx = new InventoryFixtures(dispatcher);
        InventoryFixtures.Site site = fx.site("BRANCH");
        UUID shirt = fx.variant("NONE", new BigDecimal("1000"), List.of("8900000000017"));
        UUID saree = fx.variant("PIECE", new BigDecimal("5000"), List.of());
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
        price(shirt, null, 900, today);
        price(shirt, site.id(), 850, today);
        price(saree, null, 4800, today);
        UUID piece = transactions.execute(status -> {
            UUID unit = units.create(readModels.variant(saree), null, null, BigDecimal.ONE, new BigDecimal("3000"), "TEST", UuidV7.generate()).id();
            posting.post(new Posting("TEST", UuidV7.generate(), null, null, null, UUID.randomUUID(), List.of(
                    new Movement(MovementType.OPENING, site.id(), shirt, null, BigDecimal.TEN, new BigDecimal("400")),
                    new Movement(MovementType.OPENING, site.id(), saree, unit, BigDecimal.ONE, null))));
            return unit;
        });
        String label = units.find(piece).orElseThrow().label();

        JsonNode item = api.expect(200, "GET", BASE + "/pos/items/8900000000017?locationId=" + site.id(), cashier, null);
        assertThat(item.get("price").decimalValue()).isEqualByComparingTo("850");
        assertThat(item.get("onHand").decimalValue()).isEqualByComparingTo("10");
        JsonNode scannedPiece = api.expect(200, "GET", BASE + "/pos/items/" + label + "?locationId=" + site.id(), cashier, null);
        assertThat(scannedPiece.get("price").decimalValue()).isEqualByComparingTo("4800");

        JsonNode customer = api.expect(201, "POST", BASE + "/customers", cashier, Map.of("phone", "98" + (10_000_000 + (int) (Math.random() * 89_999_999)), "name", "Meena"));
        Map<String, Object> body = Map.of("locationId", site.id(), "customerId", customer.get("id").asString(), "lines", List.of(
                Map.of("variantId", shirt, "quantity", 2, "discountPercent", 5),
                Map.of("variantId", saree, "stockUnitId", piece, "quantity", 1)), "payments", List.of(
                Map.of("methodCode", "UPI", "amount", 5000, "reference", "UPI-REF-1"), Map.of("methodCode", "CASH", "amount", 2000)));
        assertThat(api.send("POST", BASE + "/bills", cashier, body).code()).isEqualTo(IdempotencyService.KEY_REQUIRED);
        String key = "till-" + UUID.randomUUID();
        JsonNode bill = api.expect(201, "POST", BASE + "/bills", cashier, body, Map.of("Idempotency-Key", key));
        assertThat(bill.get("number").asString()).startsWith("BILL/" + site.code() + "/");
        assertThat(bill.get("total").decimalValue()).isEqualByComparingTo("6415");
        assertThat(bill.get("changeGiven").decimalValue()).isEqualByComparingTo("585");
        JsonNode again = api.expect(201, "POST", BASE + "/bills", cashier, body, Map.of("Idempotency-Key", key));
        assertThat(again.get("number").asString()).isEqualTo(bill.get("number").asString());
        assertThat(posting.balance(site.id(), shirt, null)).isEqualByComparingTo("8");
        assertThat(posting.balance(site.id(), saree, piece)).isZero();

        Map<String, Object> bigDiscount = new HashMap<>(Map.of("locationId", site.id(), "lines", List.of(Map.of("variantId", shirt, "quantity", 1,
                "discountPercent", 20)), "payments", List.of(Map.of("methodCode", "CASH", "amount", 680))));
        assertThat(api.send("POST", BASE + "/bills", cashier, bigDiscount, Map.of("Idempotency-Key", "k-" + UUID.randomUUID())).code())
                .isEqualTo(BillService.OVERRIDE_REQUIRED);
        bigDiscount.put("overrideReason", "Festival offer");
        api.expect(201, "POST", BASE + "/bills", supervisor, bigDiscount, Map.of("Idempotency-Key", "k-" + UUID.randomUUID()));

        String shirtLine = bill.get("lines").get(0).get("id").asString();
        JsonNode ret = api.expect(201, "POST", BASE + "/sales-returns", cashier, Map.of("billId", bill.get("id").asString(), "locationId", site.id(),
                "reason", "Size", "refundMode", "CREDIT_NOTE", "lines", List.of(Map.of("billLineId", shirtLine, "quantity", 1))),
                Map.of("Idempotency-Key", "r-" + UUID.randomUUID()));
        assertThat(ret.get("amount").decimalValue()).isEqualByComparingTo("807.50");
        String note = ret.get("creditNoteNumber").asString();
        assertThat(posting.balance(site.id(), shirt, null)).isEqualByComparingTo("8");

        JsonNode paidByNote = api.expect(201, "POST", BASE + "/bills", cashier, Map.of("locationId", site.id(), "lines", List.of(
                Map.of("variantId", shirt, "quantity", 1)), "payments", List.of(Map.of("methodCode", "CREDIT_NOTE", "amount", 807.50, "reference", note),
                Map.of("methodCode", "CASH", "amount", 42.50))), Map.of("Idempotency-Key", "k-" + UUID.randomUUID()));
        assertThat(api.expect(200, "GET", BASE + "/credit-notes/by-number?number=" + note, cashier, null).get("status").asString()).isEqualTo("REDEEMED");
        assertThat(api.send("POST", BASE + "/bills/" + paidByNote.get("id").asString() + ":cancel", cashier, Map.of("reason", "x"),
                Map.of("If-Match", "\"0\"")).status()).isEqualTo(403);
        api.expect(200, "POST", BASE + "/bills/" + paidByNote.get("id").asString() + ":cancel", supervisor, Map.of("reason", "Wrong item"),
                Map.of("If-Match", "\"0\""));
        assertThat(api.expect(200, "GET", BASE + "/credit-notes/by-number?number=" + note, cashier, null).get("balance").decimalValue()).isEqualByComparingTo("807.50");

        JsonNode closed = api.expect(200, "POST", BASE + "/pos-days/" + site.id() + "/" + today + ":close", supervisor, null);
        assertThat(closed.get("status").asString()).isEqualTo("CLOSED");
        assertThat(closed.get("billCount").asLong()).isEqualTo(2);
        assertThat(closed.get("cancelledCount").asLong()).isEqualTo(1);
        assertThat(closed.get("netSales").decimalValue()).isEqualByComparingTo("7095");
        assertThat(closed.get("cashInHand").decimalValue()).isEqualByComparingTo("2095");
        assertThat(api.send("POST", BASE + "/bills", cashier, body, Map.of("Idempotency-Key", "k-" + UUID.randomUUID())).code())
                .isEqualTo(BillService.DAY_CLOSED);
    }

    private void price(UUID variant, UUID location, int price, LocalDate from) {
        Map<String, Object> data = new HashMap<>();
        data.put("priceId", UuidV7.generate());
        data.put("variantId", variant);
        data.put("locationId", location);
        data.put("price", price);
        data.put("effectiveFrom", from.toString());
        new InventoryFixtures(dispatcher).send("catalog.price.changed", data);
    }
}
