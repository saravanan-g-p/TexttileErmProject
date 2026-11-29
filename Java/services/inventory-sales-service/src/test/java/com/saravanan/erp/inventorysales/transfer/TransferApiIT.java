package com.saravanan.erp.inventorysales.transfer;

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
import com.saravanan.erp.platform.security.PermissionCatalog;
import com.saravanan.erp.platform.test.ApiClient;
import com.saravanan.erp.platform.test.ServiceDatabase;
import com.saravanan.erp.platform.test.TestIdentityProvider;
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
class TransferApiIT {

    private static final int PORT = ApiClient.freePort();
    private static final String BASE = "/api/inventory-sales/v1";
    private static final TestIdentityProvider IDP = TestIdentityProvider.get();

    private final ApiClient api = new ApiClient("http://127.0.0.1:" + PORT);
    private final String admin = IDP.token(UUID.randomUUID(), PermissionCatalog.ALL.toArray(String[]::new));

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
    void aPartRollIsCutAtDispatchAndShortageIsPostedOnReceipt() {
        InventoryFixtures fx = new InventoryFixtures(dispatcher);
        InventoryFixtures.Site warehouse = fx.site("WAREHOUSE");
        InventoryFixtures.Site branch = fx.site("BRANCH");
        UUID shirt = fx.variant("NONE", new BigDecimal("800"), List.of());
        UUID silk = fx.variant("ROLL", new BigDecimal("400"), List.of());
        UUID actor = UUID.randomUUID();
        UUID roll = transactions.execute(status -> {
            UUID unit = units.create(readModels.variant(silk), null, null, new BigDecimal("40"), new BigDecimal("150"), "TEST", UuidV7.generate()).id();
            posting.post(new Posting("TEST", UuidV7.generate(), null, null, null, actor, List.of(
                    new Movement(MovementType.OPENING, warehouse.id(), shirt, null, new BigDecimal("20"), new BigDecimal("300")),
                    new Movement(MovementType.OPENING, warehouse.id(), silk, unit, new BigDecimal("40"), null))));
            return unit;
        });

        JsonNode transfer = api.expect(201, "POST", BASE + "/transfers", admin, Map.of("fromLocationId", warehouse.id(), "toLocationId", branch.id(),
                "lines", List.of(Map.of("variantId", shirt, "quantity", 5), Map.of("variantId", silk, "quantity", 15))));
        String id = transfer.get("id").asString();
        assertThat(transfer.get("number").asString()).startsWith("TRF/" + warehouse.code() + "/");
        String shirtLine = transfer.get("lines").get(0).get("id").asString();
        String silkLine = transfer.get("lines").get(1).get("id").asString();

        JsonNode dispatched = api.expect(200, "POST", BASE + "/transfers/" + id + ":dispatch", admin, Map.of("lines", List.of(
                Map.of("lineId", shirtLine, "quantity", 5),
                Map.of("lineId", silkLine, "units", List.of(Map.of("stockUnitId", roll, "quantity", 15))))), Map.of("If-Match", "\"0\""));
        JsonNode cut = dispatched.get("lines").get(1).get("units").get(0);
        assertThat(cut.get("cutFromUnitId").asString()).isEqualTo(roll.toString());
        UUID child = UUID.fromString(cut.get("stockUnitId").asString());
        assertThat(posting.balance(warehouse.id(), silk, roll)).isEqualByComparingTo("25");
        assertThat(posting.balance(branch.transit(), silk, child)).isEqualByComparingTo("15");
        assertThat(posting.balance(branch.transit(), shirt, null)).isEqualByComparingTo("5");

        api.expect(200, "POST", BASE + "/transfers/" + id + ":receive", admin, Map.of("lines", List.of(
                Map.of("lineId", shirtLine, "receivedQuantity", 4),
                Map.of("lineId", silkLine, "units", List.of(Map.of("stockUnitId", child, "receivedQuantity", 15))))), Map.of("If-Match", "\"1\""));
        assertThat(posting.balance(branch.id(), shirt, null)).isEqualByComparingTo("4");
        assertThat(posting.balance(branch.transit(), shirt, null)).isZero();
        assertThat(posting.balance(branch.id(), silk, child)).isEqualByComparingTo("15");
        JsonNode card = api.expect(200, "GET", BASE + "/stock/ledger?variantId=" + shirt + "&locationId=" + branch.transit(), admin, null);
        assertThat(card.get("items").findValuesAsString("movementType")).contains("TRANSIT_SHORTAGE");
        // The shortage left the company at the average cost; transfers alone never change it.
        assertThat(posting.averageCost(shirt)).isEqualByComparingTo("300");
    }
}
