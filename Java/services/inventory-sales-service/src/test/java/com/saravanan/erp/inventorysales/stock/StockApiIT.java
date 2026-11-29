package com.saravanan.erp.inventorysales.stock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.saravanan.erp.inventorysales.adjustment.AdjustmentService;
import com.saravanan.erp.platform.events.EventDispatcher;
import com.saravanan.erp.platform.id.UuidV7;
import com.saravanan.erp.platform.security.PermissionCatalog;
import com.saravanan.erp.platform.test.ApiClient;
import com.saravanan.erp.platform.test.ServiceDatabase;
import com.saravanan.erp.platform.test.TestIdentityProvider;
import com.saravanan.erp.platform.web.ApiException;
import java.math.BigDecimal;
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
class StockApiIT {

    private static final int PORT = ApiClient.freePort();
    private static final String BASE = "/api/inventory-sales/v1";
    private static final TestIdentityProvider IDP = TestIdentityProvider.get();

    private final ApiClient api = new ApiClient("http://127.0.0.1:" + PORT);
    private final String clerk = IDP.token(UUID.randomUUID(), PermissionCatalog.INVENTORY_ADJUST, PermissionCatalog.INVENTORY_VIEW,
            PermissionCatalog.INVENTORY_ADJUST_APPROVE);
    private final String manager = IDP.token(UUID.randomUUID(), PermissionCatalog.ALL.toArray(String[]::new));

    @Autowired
    EventDispatcher dispatcher;
    @Autowired
    StockPosting posting;
    @Autowired
    TransactionTemplate transactions;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ServiceDatabase.register(registry, "inventory_sales");
        TestIdentityProvider.register(registry);
        registry.add("server.port", () -> PORT);
    }

    @Test
    void readModelsKeepTheNewestVersionOfEachPart() {
        InventoryFixtures fx = new InventoryFixtures(dispatcher);
        UUID id = UuidV7.generate();
        UUID product = UuidV7.generate();
        fx.variant(id, product, "SKUV" + id.toString().substring(30), "NONE", new BigDecimal("999"), List.of("8901234567890"), 2, 3, "Cotton kurta");
        fx.variant(id, product, "SKUV" + id.toString().substring(30), "NONE", new BigDecimal("500"), List.of("1111111111116"), 1, 4, "Cotton kurti");
        JsonNode scan = api.expect(200, "GET", BASE + "/scan/8901234567890", clerk, null);
        assertThat(scan.get("kind").asString()).isEqualTo("VARIANT");
        assertThat(scan.get("variant").get("mrp").decimalValue()).isEqualByComparingTo("999");
        assertThat(scan.get("variant").get("productName").asString()).isEqualTo("Cotton kurti");
        assertThat(api.send("GET", BASE + "/scan/1111111111116", clerk, null).status()).isEqualTo(404);
    }

    @Test
    void openingStockNeedsASecondUserAndIssuesRollLabels() {
        InventoryFixtures fx = new InventoryFixtures(dispatcher);
        InventoryFixtures.Site site = fx.site("BRANCH");
        UUID shirt = fx.variant("NONE", new BigDecimal("800"), List.of());
        UUID fabric = fx.variant("ROLL", new BigDecimal("300"), List.of());

        JsonNode adjustment = api.expect(201, "POST", BASE + "/stock-adjustments", clerk, Map.of(
                "locationId", site.id(), "reasonCode", "OPENING_STOCK", "lines", List.of(
                        Map.of("variantId", shirt, "quantity", 10, "unitCost", 400),
                        Map.of("variantId", fabric, "quantity", 42.5, "unitCost", 120, "lotNumber", "L-77"))));
        String id = adjustment.get("id").asString();
        assertThat(adjustment.get("status").asString()).isEqualTo("PENDING");
        assertThat(api.send("POST", BASE + "/stock-adjustments/" + id + ":approve", clerk, null, Map.of("If-Match", "\"0\"")).code())
                .isEqualTo(AdjustmentService.SELF_APPROVAL);

        JsonNode posted = api.expect(200, "POST", BASE + "/stock-adjustments/" + id + ":approve", manager, null, Map.of("If-Match", "\"0\""));
        assertThat(posted.get("status").asString()).isEqualTo("POSTED");
        assertThat(posted.get("number").asString()).startsWith("ADJ/" + site.code() + "/");
        String label = posted.get("lines").get(1).get("label").asString();
        assertThat(label).matches("22[0-9]{11}");
        assertThat(api.send("POST", BASE + "/stock-adjustments/" + id + ":approve", manager, null, Map.of("If-Match", "\"1\"")).code())
                .isEqualTo(AdjustmentService.NOT_PENDING);

        JsonNode stock = api.expect(200, "GET", BASE + "/stock?locationId=" + site.id(), clerk, null);
        assertThat(stock.get("totalItems").asInt()).isEqualTo(2);
        JsonNode unit = api.expect(200, "GET", BASE + "/stock-units/" + label, clerk, null);
        assertThat(unit.get("onHand").get(0).get("quantity").decimalValue()).isEqualByComparingTo("42.5");

        // A count difference larger than the stock on hand is refused at approval and nothing moves.
        JsonNode tooMuch = api.expect(201, "POST", BASE + "/stock-adjustments", clerk, Map.of(
                "locationId", site.id(), "reasonCode", "COUNT_DIFFERENCE", "lines", List.of(Map.of("variantId", shirt, "quantity", -11))));
        assertThat(api.send("POST", BASE + "/stock-adjustments/" + tooMuch.get("id").asString() + ":approve", manager, null,
                Map.of("If-Match", "\"0\"")).code()).isEqualTo(StockPosting.INSUFFICIENT_STOCK);
        assertThat(posting.balance(site.id(), shirt, null)).isEqualByComparingTo("10");

        // Cutting 2.5 m of damage off the roll names the roll.
        String rollId = unit.get("unit").get("id").asString();
        JsonNode damage = api.expect(201, "POST", BASE + "/stock-adjustments", clerk, Map.of(
                "locationId", site.id(), "reasonCode", "DAMAGE", "lines", List.of(Map.of("variantId", fabric, "stockUnitId", rollId, "quantity", -2.5))));
        api.expect(200, "POST", BASE + "/stock-adjustments/" + damage.get("id").asString() + ":approve", manager, null, Map.of("If-Match", "\"0\""));
        JsonNode card = api.expect(200, "GET", BASE + "/stock/ledger?stockUnitId=" + rollId, clerk, null);
        assertThat(card.get("items").get(0).get("balanceAfter").decimalValue()).isEqualByComparingTo("40");
        assertThat(card.get("items").get(0).get("value").decimalValue()).isEqualByComparingTo("-300");

        String outsider = IDP.tokenForLocations(UUID.randomUUID(), List.of(UUID.randomUUID()), PermissionCatalog.INVENTORY_VIEW);
        assertThat(api.expect(200, "GET", BASE + "/stock?locationId=" + site.id(), outsider, null).get("totalItems").asInt()).isZero();
    }

    @Test
    void receiptsRecalculateTheMovingAverageAndIssuesUseIt() {
        InventoryFixtures fx = new InventoryFixtures(dispatcher);
        InventoryFixtures.Site site = fx.site("WAREHOUSE");
        UUID item = fx.variant("NONE", new BigDecimal("500"), List.of());
        UUID actor = UUID.randomUUID();
        post(actor, new Movement(MovementType.GRN_RECEIPT, site.id(), item, null, new BigDecimal("10"), new BigDecimal("100")));
        post(actor, new Movement(MovementType.GRN_RECEIPT, site.id(), item, null, new BigDecimal("10"), new BigDecimal("120")));
        assertThat(posting.averageCost(item)).isEqualByComparingTo("110");

        List<LedgerRow> moved = post(actor, Movement.of(MovementType.TRANSFER_OUT, site.id(), item, null, new BigDecimal("4")),
                Movement.of(MovementType.TRANSFER_IN, site.transit(), item, null, new BigDecimal("4")));
        assertThat(moved).extracting(LedgerRow::unitCost).allMatch(cost -> cost.compareTo(new BigDecimal("110")) == 0);
        assertThat(posting.averageCost(item)).isEqualByComparingTo("110");

        assertThatThrownBy(() -> post(actor, Movement.of(MovementType.SALE, site.id(), item, null, new BigDecimal("16.001"))))
                .isInstanceOf(ApiException.class).hasMessageContaining("Only 16");
        List<LedgerRow> sold = post(actor, Movement.of(MovementType.SALE, site.id(), item, null, new BigDecimal("16")));
        assertThat(sold.get(0).value()).isEqualByComparingTo("-1760");
        assertThat(posting.balance(site.id(), item, null)).isZero();
        assertThat(posting.balance(site.transit(), item, null)).isEqualByComparingTo("4");
    }

    @Test
    void postedGrnReceivesAcceptedGoodsAndQuarantinesRejectsUntilReturned() {
        InventoryFixtures fx = new InventoryFixtures(dispatcher);
        InventoryFixtures.Site site = fx.site("BRANCH");
        UUID shirt = fx.variant("NONE", new BigDecimal("800"), List.of());
        UUID silk = fx.variant("ROLL", new BigDecimal("400"), List.of());
        UUID grnId = UuidV7.generate();
        UUID goodRoll = UuidV7.generate();
        UUID badRoll = UuidV7.generate();
        UUID actor = UUID.randomUUID();
        fx.send("purchase.grn.posted", Map.of("grnId", grnId, "number", "GRN/X/1", "siteId", site.id(), "businessDate", "2026-11-28",
                "postedBy", actor, "lines", List.of(
                        Map.of("grnLineId", UuidV7.generate(), "variantId", shirt, "acceptedQuantity", 8, "rejectedQuantity", 2,
                                "unitPrice", 100, "landedUnitCost", 105.1724, "units", List.of()),
                        Map.of("grnLineId", UuidV7.generate(), "variantId", silk, "acceptedQuantity", 25, "rejectedQuantity", 26,
                                "unitPrice", 200, "landedUnitCost", 210.3448, "units", List.of(
                                        Map.of("unitRef", goodRoll, "quantity", 25, "accepted", true),
                                        Map.of("unitRef", badRoll, "quantity", 26, "lotNumber", "L2", "accepted", false))))));
        assertThat(posting.balance(site.id(), shirt, null)).isEqualByComparingTo("8");
        assertThat(posting.balance(site.quarantine(), shirt, null)).isEqualByComparingTo("2");
        JsonNode site1 = api.expect(200, "GET", BASE + "/stock?locationId=" + site.id() + "&variantId=" + silk, clerk, null);
        assertThat(site1.get("items").get(0).get("label").asString()).matches("22[0-9]{11}");
        assertThat(site1.get("items").get(0).get("unitCost").decimalValue()).isEqualByComparingTo("210.3448");
        JsonNode quarantined = api.expect(200, "GET", BASE + "/stock?locationId=" + site.quarantine() + "&variantId=" + silk, clerk, null);
        assertThat(quarantined.get("items").get(0).get("quantity").decimalValue()).isEqualByComparingTo("26");

        fx.send("purchase.return.posted", Map.of("returnId", UuidV7.generate(), "number", "PRN/X/1", "grnId", grnId, "siteId", site.id(),
                "businessDate", "2026-11-28", "postedBy", actor, "lines", List.of(
                        Map.of("variantId", shirt, "quantity", 2, "unitPrice", 100),
                        Map.of("variantId", silk, "grnUnitRef", badRoll, "quantity", 26, "unitPrice", 200))));
        assertThat(posting.balance(site.quarantine(), shirt, null)).isZero();
        assertThat(api.expect(200, "GET", BASE + "/stock?locationId=" + site.quarantine(), clerk, null).get("totalItems").asInt()).isZero();
    }

    private List<LedgerRow> post(UUID actor, Movement... movements) {
        return transactions.execute(status -> posting.post(new Posting("TEST", UuidV7.generate(), null, null, null, actor, List.of(movements))));
    }
}
