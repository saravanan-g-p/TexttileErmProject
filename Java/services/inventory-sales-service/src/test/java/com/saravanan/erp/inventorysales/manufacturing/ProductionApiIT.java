package com.saravanan.erp.inventorysales.manufacturing;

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
class ProductionApiIT {

    private static final int PORT = ApiClient.freePort();
    private static final String BASE = "/api/inventory-sales/v1/production-orders";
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
    void materialsAreIssuedAtCostAndOutputIsCostedWithPieceRate() {
        InventoryFixtures fx = new InventoryFixtures(dispatcher);
        InventoryFixtures.Site unit = fx.site("MANUFACTURING");
        UUID fabric = fx.variant("ROLL", new BigDecimal("300"), List.of());
        UUID buttons = fx.variant("NONE", new BigDecimal("5"), List.of());
        UUID kurta = fx.variant("PIECE", new BigDecimal("1500"), List.of());
        UUID roll = transactions.execute(status -> {
            UUID r = units.create(readModels.variant(fabric), null, null, new BigDecimal("30"), new BigDecimal("120"), "TEST", UuidV7.generate()).id();
            posting.post(new Posting("TEST", UuidV7.generate(), null, null, null, UUID.randomUUID(), List.of(
                    new Movement(MovementType.OPENING, unit.id(), fabric, r, new BigDecimal("30"), null),
                    new Movement(MovementType.OPENING, unit.id(), buttons, null, new BigDecimal("100"), new BigDecimal("2")))));
            return r;
        });

        JsonNode order = api.expect(201, "POST", BASE, admin, Map.of("locationId", unit.id(), "outputVariantId", kurta, "plannedQuantity", 4,
                "pieceRate", 75, "components", List.of(Map.of("variantId", fabric, "quantity", 10), Map.of("variantId", buttons, "quantity", 24))));
        String id = order.get("id").asString();
        assertThat(order.get("number").asString()).startsWith("MO/" + unit.code() + "/");
        api.expect(200, "POST", BASE + "/" + id + ":release", admin, null, Map.of("If-Match", "\"0\""));
        JsonNode issued = api.expect(200, "POST", BASE + "/" + id + ":issue", admin, Map.of("lines", List.of(
                Map.of("componentId", order.get("components").get(0).get("id").asString(), "stockUnitId", roll, "quantity", 10.5),
                Map.of("componentId", order.get("components").get(1).get("id").asString(), "quantity", 24))), Map.of("If-Match", "\"1\""));
        // 10.5 m at 120 and 24 buttons at 2.
        assertThat(issued.get("materialCost").decimalValue()).isEqualByComparingTo("1308");
        assertThat(posting.balance(unit.id(), fabric, roll)).isEqualByComparingTo("19.5");

        assertThat(api.send("POST", BASE + "/" + id + ":complete", admin, Map.of("quantity", 3.5), Map.of("If-Match", "\"2\"")).code())
                .isEqualTo(ProductionService.WHOLE_PIECES);
        JsonNode done = api.expect(200, "POST", BASE + "/" + id + ":complete", admin, Map.of("quantity", 4), Map.of("If-Match", "\"2\""));
        // (1308 + 4 x 75) / 4
        assertThat(done.get("unitCost").decimalValue()).isEqualByComparingTo("402");
        assertThat(done.get("outputLabels")).hasSize(4);
        assertThat(done.get("status").asString()).isEqualTo("COMPLETED");
    }
}
