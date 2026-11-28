package com.saravanan.erp.masterdata.partner;

import static org.assertj.core.api.Assertions.assertThat;

import com.saravanan.erp.platform.security.PermissionCatalog;
import com.saravanan.erp.platform.test.ApiClient;
import com.saravanan.erp.platform.test.ServiceDatabase;
import com.saravanan.erp.platform.test.TestIdentityProvider;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
class PartnersPricesApiIT {

    private static final int PORT = ApiClient.freePort();
    private static final String BASE = "/api/master-data/v1";
    private static final TestIdentityProvider IDP = TestIdentityProvider.get();

    private final ApiClient api = new ApiClient("http://127.0.0.1:" + PORT);
    private final String admin = IDP.token(UUID.randomUUID(), PermissionCatalog.ALL.toArray(String[]::new));

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ServiceDatabase.register(registry, "master_data");
        TestIdentityProvider.register(registry);
        registry.add("server.port", () -> PORT);
    }

    @Test
    void vendorsAreCreatedEditedAndDeactivatedWithTheirCodeFixed() {
        String code = "V" + ThreadLocalRandom.current().nextInt(1_000_000);
        Map<String, Object> body = vendorBody(code, "Kanchi Silks");
        JsonNode vendor = api.expect(201, "POST", BASE + "/vendors", admin, body);
        assertThat(vendor.get("paymentTermsDays").asInt()).isEqualTo(30);
        assertThat(api.send("POST", BASE + "/vendors", admin, body).code()).isEqualTo(VendorService.CODE_TAKEN);
        String id = vendor.get("id").asString();

        Map<String, Object> renamed = vendorBody(code, "Kanchi Silk House");
        JsonNode updated = api.expect(200, "PUT", BASE + "/vendors/" + id, admin, renamed, Map.of("If-Match", "\"0\""));
        assertThat(updated.get("name").asString()).isEqualTo("Kanchi Silk House");
        assertThat(api.send("PUT", BASE + "/vendors/" + id, admin, renamed, Map.of("If-Match", "\"0\"")).status()).isEqualTo(412);

        JsonNode found = api.expect(200, "GET", BASE + "/vendors?q=kanchi", admin, null);
        assertThat(found.get("items").findValuesAsString("code")).contains(code);

        String noPermission = IDP.token(UUID.randomUUID());
        assertThat(api.send("POST", BASE + "/vendors", noPermission, vendorBody(code + "X", "X")).status()).isEqualTo(403);
        JsonNode inactive = api.expect(200, "POST", BASE + "/vendors/" + id + ":deactivate", admin, null, Map.of("If-Match", "\"1\""));
        assertThat(inactive.get("active").asBoolean()).isFalse();
    }

    @Test
    void paymentMethodsAreSeeded() {
        JsonNode methods = api.expect(200, "GET", BASE + "/payment-methods", admin, null);
        assertThat(methods.findValuesAsString("code")).startsWith("CASH", "CARD", "UPI", "CREDIT_NOTE");
    }

    @Test
    void pricesAreAppendOnlyNeverAboveMrpOrBackdatedAndALocationPriceWins() {
        JsonNode category = api.expect(201, "POST", BASE + "/categories", admin,
                Map.of("code", "PC" + ThreadLocalRandom.current().nextInt(1_000_000), "name", "Sarees"));
        Map<String, Object> product = new java.util.LinkedHashMap<>();
        product.put("code", "PP" + ThreadLocalRandom.current().nextInt(1_000_000));
        product.put("name", "Silk saree");
        product.put("categoryId", category.get("id").asString());
        product.put("itemType", "FINISHED");
        product.put("stockUom", "PCS");
        product.put("saleable", true);
        product.put("purchasable", true);
        product.put("manufactured", false);
        product.put("variants", List.of(Map.of("colourCode", "RED", "mrp", 5000)));
        JsonNode created = api.expect(201, "POST", BASE + "/products", admin, product);
        String variantId = created.get("variants").get(0).get("id").asString();
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));

        assertThat(api.send("POST", BASE + "/prices", admin, prices(variantId, null, 5000.01, today)).code()).isEqualTo(PriceCodes.ABOVE_MRP);
        assertThat(api.send("POST", BASE + "/prices", admin, prices(variantId, null, 4000, today.minusDays(1))).code()).isEqualTo(PriceCodes.BACKDATED);
        api.expect(201, "POST", BASE + "/prices", admin, prices(variantId, null, 4500, today));
        assertThat(api.send("POST", BASE + "/prices", admin, prices(variantId, null, 4400, today)).code()).isEqualTo(PriceCodes.DUPLICATE);

        JsonNode location = createBranch();
        api.expect(201, "POST", BASE + "/prices", admin, prices(variantId, location.get("id").asString(), 4200, today));
        JsonNode list = api.expect(200, "GET", BASE + "/prices?q=" + created.get("variants").get(0).get("sku").asString()
                + "&locationId=" + location.get("id").asString(), admin, null);
        JsonNode row = list.get("items").get(0);
        assertThat(row.get("basePrice").decimalValue()).isEqualByComparingTo("4500");
        assertThat(row.get("effectivePrice").decimalValue()).isEqualByComparingTo("4200");
        assertThat(api.expect(200, "GET", BASE + "/prices/history?variantId=" + variantId, admin, null)).hasSize(2);
    }

    private JsonNode createBranch() {
        String code = "PB" + ThreadLocalRandom.current().nextInt(100000);
        JsonNode entity = api.expect(201, "POST", BASE + "/legal-entities", admin,
                Map.of("code", code, "legalName", "Prices Ltd", "pan", pan(), "fyStartMonth", 4));
        return api.expect(201, "POST", BASE + "/locations", admin, Map.of("code", code, "name", "Branch", "locationType", "BRANCH",
                "legalEntityId", entity.get("id").asString(), "stateCode", "33",
                "address", Map.of("line1", "1 Road", "city", "Chennai", "pincode", "600001"), "stockHolding", true));
    }

    private static Map<String, Object> prices(String variantId, String locationId, double price, LocalDate from) {
        Map<String, Object> entry = new java.util.HashMap<>();
        entry.put("variantId", variantId);
        entry.put("locationId", locationId);
        entry.put("price", price);
        entry.put("effectiveFrom", from.toString());
        return Map.of("prices", List.of(entry));
    }

    private static Map<String, Object> vendorBody(String code, String name) {
        return Map.of("code", code, "name", name, "phone", "+91 44 2434 0000", "stateCode", "33",
                "address", Map.of("line1", "5 Gandhi Road", "city", "Kanchipuram", "pincode", "631501"), "paymentTermsDays", 30);
    }

    private static String pan() {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < 5; i++) {
            s.append((char) ('A' + r.nextInt(26)));
        }
        return s.append(String.format("%04d", r.nextInt(10000))).append((char) ('A' + r.nextInt(26))).toString();
    }

    /** Codes from the price service, kept here so the test reads clearly. */
    static final class PriceCodes {
        static final String ABOVE_MRP = "PRICE_ABOVE_MRP";
        static final String BACKDATED = "PRICE_BACKDATED";
        static final String DUPLICATE = "PRICE_ALREADY_SET";
    }
}
