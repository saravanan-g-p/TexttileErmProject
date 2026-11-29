package com.saravanan.erp.masterdata.catalog;

import static com.saravanan.erp.masterdata.catalog.CatalogPermissions.MANAGE_BARCODE;
import static com.saravanan.erp.masterdata.catalog.CatalogPermissions.MANAGE_BRAND;
import static com.saravanan.erp.masterdata.catalog.CatalogPermissions.MANAGE_CATEGORY;
import static com.saravanan.erp.masterdata.catalog.CatalogPermissions.MANAGE_PRODUCT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.saravanan.erp.masterdata.catalog.barcode.Ean13;
import com.saravanan.erp.platform.test.ServiceDatabase;
import com.saravanan.erp.platform.test.TestIdentityProvider;
import com.saravanan.erp.platform.time.BusinessCalendar;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The catalog API end to end: real HTTP, tokens from a local OIDC issuer, and MySQL 8.4 provisioned like
 * production. Each test creates its own codes, so tests do not depend on each other.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CatalogApiIT {

    private static final String SCHEMA = "master_data";
    private static final String BASE = "/api/master-data/v1";
    private static final int ER_TABLEACCESS_DENIED = 1142;
    private static final int ER_DUP_ENTRY = 1062;
    private static final int ER_CHECK_CONSTRAINT_VIOLATED = 3819;

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TestIdentityProvider IDP = TestIdentityProvider.get();

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final UUID admin = UUID.randomUUID();
    private final String adminToken = IDP.token(admin, MANAGE_CATEGORY, MANAGE_BRAND, MANAGE_PRODUCT, MANAGE_BARCODE);

    @Autowired
    private Environment environment;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ServiceDatabase.register(registry, SCHEMA);
        TestIdentityProvider.register(registry);
    }

    // ---------------------------------------------------------------- migration and units

    @Test
    void flywayHistoryStartsWithV1V2AndV3AndTheUnitsAreSeeded() throws Exception {
        List<String> versions = new ArrayList<>();
        try (Connection connection = ServiceDatabase.connectAsRuntimeUser(SCHEMA);
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "SELECT version, success FROM flyway_schema_history WHERE version IS NOT NULL ORDER BY installed_rank")) {
            while (rs.next()) {
                assertThat(rs.getBoolean("success")).isTrue();
                versions.add(rs.getString("version"));
            }
        }
        assertThat(versions).startsWith("1", "2", "3").doesNotHaveDuplicates();

        JsonNode units = get(BASE + "/uoms");
        Map<String, Integer> decimals = new LinkedHashMap<>();
        units.get("items").forEach(unit -> decimals.put(unit.get("code").asString(), unit.get("decimalsAllowed").asInt()));
        assertThat(decimals).containsExactly(Map.entry("BDL", 0), Map.entry("MTR", 3), Map.entry("PCS", 0), Map.entry("ROLL", 0));
        String mtrId = units.get("items").get(1).get("id").asString();
        assertThat(get(BASE + "/uoms/" + mtrId).get("name").asString()).isEqualTo("Metre");
        assertProblem(send("GET", BASE + "/uoms/" + UUID.randomUUID(), adminToken, null, null), 404, "UOM_NOT_FOUND");
        // Read-only (decision D5): there is no write route.
        assertThat(send("POST", BASE + "/uoms", adminToken, null, Map.of("code", "KG")).statusCode()).isEqualTo(405);
    }

    // ---------------------------------------------------------------- security

    @Test
    void readsNeedAnyValidTokenAndWritesNeedTheirOwnPermission() throws Exception {
        assertThat(send("GET", BASE + "/products", null, null, null).statusCode()).isEqualTo(401);
        String readOnly = IDP.token(UUID.randomUUID());
        for (String path : List.of("/uoms", "/categories", "/brands", "/products", "/variants")) {
            assertThat(send("GET", BASE + path, readOnly, null, null).statusCode()).as(path).isEqualTo(200);
        }
        assertThat(send("POST", BASE + "/categories", readOnly, null, categoryBody(newCode("C"), null)).statusCode()).isEqualTo(403);
        assertThat(send("POST", BASE + "/brands", readOnly, null, brandBody(newCode("B"))).statusCode()).isEqualTo(403);

        JsonNode category = createCategory(null);
        JsonNode product = createProduct(productBody(newCode("P"), category, null, "FINISHED", null, "PCS", List.of(variantBody("M", "RED"))));
        String variantId = product.get("variants").get(0).get("id").asString();

        String barcodeOnly = IDP.token(UUID.randomUUID(), MANAGE_BARCODE);
        assertThat(send("PUT", BASE + "/products/" + product.get("id").asString(), barcodeOnly, "\"0\"",
                updateBody(product, "Renamed", category.get("id").asString(), null)).statusCode()).isEqualTo(403);
        assertThat(send("PUT", BASE + "/variants/" + variantId, barcodeOnly, "\"0\"", Map.of()).statusCode()).isEqualTo(403);
        assertThat(send("POST", BASE + "/products", barcodeOnly, null,
                productBody(newCode("P"), category, null, "FINISHED", null, "PCS", null)).statusCode()).isEqualTo(403);
        HttpResponse<String> issued = send("POST", BASE + "/variants/" + variantId + "/barcodes", barcodeOnly, null,
                Map.of("barcodeType", "VARIANT"));
        assertThat(issued.statusCode()).as(issued.body()).isEqualTo(201);

        String productOnly = IDP.token(UUID.randomUUID(), MANAGE_PRODUCT);
        assertThat(send("POST", BASE + "/variants/" + variantId + "/barcodes", productOnly, null,
                Map.of("barcodeType", "VARIANT")).statusCode()).isEqualTo(403);
        assertThat(send("POST", BASE + "/categories", productOnly, null, categoryBody(newCode("C"), null)).statusCode()).isEqualTo(403);
    }

    // ---------------------------------------------------------------- categories

    @Test
    void categoriesFormATreeOfAtMostFiveLevelsWithoutCycles() throws Exception {
        JsonNode level1 = createCategory(null);
        JsonNode level2 = createCategory(level1);
        JsonNode level3 = createCategory(level2);
        JsonNode level4 = createCategory(level3);
        JsonNode level5 = createCategory(level4);

        JsonNode read = get(BASE + "/categories/" + level5.get("id").asString());
        List<String> path = new ArrayList<>();
        read.get("path").forEach(entry -> path.add(entry.get("code").asString()));
        assertThat(path).containsExactly(code(level1), code(level2), code(level3), code(level4), code(level5));

        assertProblem(send("POST", BASE + "/categories", adminToken, null, categoryBody(newCode("C"), level5)),
                422, "CATEGORY_TOO_DEEP");

        // Moving level2 under level4 would put it below itself.
        assertProblem(send("PUT", BASE + "/categories/" + level2.get("id").asString(), adminToken, etag(level2),
                categoryUpdate("Moved", level4.get("id").asString())), 422, "CATEGORY_CYCLE");
        assertProblem(send("PUT", BASE + "/categories/" + level2.get("id").asString(), adminToken, etag(level2),
                categoryUpdate("Moved", level2.get("id").asString())), 422, "CATEGORY_CYCLE");

        // level4 with level5 is a two-level subtree: it fits under a level-3 category, not under a level-4 one.
        JsonNode other = createCategory(null);
        JsonNode otherChild = createCategory(other);
        JsonNode otherGrandchild = createCategory(otherChild);
        JsonNode otherLevel4 = createCategory(otherGrandchild);
        HttpResponse<String> tooDeep = send("PUT", BASE + "/categories/" + level4.get("id").asString(), adminToken, etag(level4),
                categoryUpdate("Level 4", otherLevel4.get("id").asString()));
        assertProblem(tooDeep, 422, "CATEGORY_TOO_DEEP");
        HttpResponse<String> moved = send("PUT", BASE + "/categories/" + level4.get("id").asString(), adminToken, etag(level4),
                categoryUpdate("Level 4", otherGrandchild.get("id").asString()));
        assertThat(moved.statusCode()).as(moved.body()).isEqualTo(200);
        assertThat(JSON.readTree(moved.body()).get("parentId").asString()).isEqualTo(otherGrandchild.get("id").asString());
        assertThat(JSON.readTree(moved.body()).get("path").size()).isEqualTo(4);

        assertProblem(send("POST", BASE + "/categories", adminToken, null, categoryBody(code(level1), null)), 409, "CODE_TAKEN");
        assertThat(auditActions("category", level4.get("id").asString())).containsExactly("CREATE", "UPDATE");
    }

    @Test
    void aCategoryWithActiveProductsOrChildrenCannotBeDeactivated() throws Exception {
        JsonNode parent = createCategory(null);
        JsonNode child = createCategory(parent);
        assertProblem(send("POST", BASE + "/categories/" + id(parent) + ":deactivate", adminToken, etag(parent), null),
                409, "HAS_ACTIVE_CHILDREN");

        JsonNode product = createProduct(productBody(newCode("P"), child, null, "FINISHED", null, "PCS", null));
        assertProblem(send("POST", BASE + "/categories/" + id(child) + ":deactivate", adminToken, etag(child), null),
                409, "HAS_ACTIVE_PRODUCTS");

        assertThat(send("POST", BASE + "/products/" + id(product) + ":deactivate", adminToken, etag(product), null).statusCode())
                .isEqualTo(200);
        JsonNode inactiveChild = JSON.readTree(send("POST", BASE + "/categories/" + id(child) + ":deactivate", adminToken,
                etag(child), null).body());
        assertThat(inactiveChild.get("active").asBoolean()).isFalse();
        JsonNode inactiveParent = JSON.readTree(send("POST", BASE + "/categories/" + id(parent) + ":deactivate", adminToken,
                etag(parent), null).body());
        assertThat(inactiveParent.get("active").asBoolean()).isFalse();

        // A child cannot come back before its parent; a product cannot come back while its category is inactive.
        assertProblem(send("POST", BASE + "/categories/" + id(child) + ":activate", adminToken, etag(inactiveChild), null),
                409, "CATEGORY_INACTIVE");
        JsonNode inactiveProduct = get(BASE + "/products/" + id(product));
        assertProblem(send("POST", BASE + "/products/" + id(product) + ":activate", adminToken, etag(inactiveProduct), null),
                409, "CATEGORY_INACTIVE");
        assertThat(send("POST", BASE + "/categories/" + id(parent) + ":activate", adminToken, etag(inactiveParent), null).statusCode())
                .isEqualTo(200);
        assertThat(send("POST", BASE + "/categories/" + id(child) + ":activate", adminToken, etag(inactiveChild), null).statusCode())
                .isEqualTo(200);
        assertThat(send("POST", BASE + "/products/" + id(product) + ":activate", adminToken, etag(inactiveProduct), null).statusCode())
                .isEqualTo(200);
    }

    @Test
    void listsCategoriesByParentWithRootForTheTopLevel() throws Exception {
        String prefix = newPrefix();
        JsonNode top = createCategory(prefix + "-A", null);
        createCategory(prefix + "-B", top);
        createCategory(prefix + "-C", top);
        assertThat(codes(get(BASE + "/categories?parentId=root&q=" + prefix))).containsExactly(prefix + "-A");
        assertThat(codes(get(BASE + "/categories?parentId=" + id(top)))).containsExactly(prefix + "-B", prefix + "-C");
        assertThat(get(BASE + "/categories?q=" + prefix + "&size=2").get("totalPages").asInt()).isEqualTo(2);
        assertProblem(send("GET", BASE + "/categories?parentId=nope", adminToken, null, null), 400, "VALIDATION_FAILED");
    }

    // ---------------------------------------------------------------- brands

    @Test
    void brandsAreOptionalButMustBeActiveWhenSupplied() throws Exception {
        JsonNode category = createCategory(null);
        JsonNode brand = createBrand();
        JsonNode noBrand = createProduct(productBody(newCode("P"), category, null, "FINISHED", null, "PCS", null));
        assertThat(noBrand.has("brandId")).isFalse();

        JsonNode branded = createProduct(productBody(newCode("P"), category, brand, "FINISHED", null, "PCS", null));
        assertProblem(send("POST", BASE + "/brands/" + id(brand) + ":deactivate", adminToken, etag(brand), null),
                409, "HAS_ACTIVE_PRODUCTS");

        // Removing the brand is allowed; then the brand can be deactivated.
        HttpResponse<String> removed = send("PUT", BASE + "/products/" + id(branded), adminToken, etag(branded),
                updateBody(branded, "No brand now", id(category), null));
        assertThat(removed.statusCode()).as(removed.body()).isEqualTo(200);
        assertThat(JSON.readTree(removed.body()).has("brandId")).isFalse();
        JsonNode inactiveBrand = JSON.readTree(send("POST", BASE + "/brands/" + id(brand) + ":deactivate", adminToken, etag(brand), null).body());
        assertThat(inactiveBrand.get("active").asBoolean()).isFalse();

        assertProblem(send("POST", BASE + "/products", adminToken, null,
                productBody(newCode("P"), category, inactiveBrand, "FINISHED", null, "PCS", null)), 409, "BRAND_INACTIVE");
        assertProblem(send("PUT", BASE + "/products/" + id(noBrand), adminToken, etag(noBrand),
                updateBody(noBrand, "Name", id(category), id(inactiveBrand))), 409, "BRAND_INACTIVE");
        assertProblem(send("PUT", BASE + "/products/" + id(noBrand), adminToken, etag(noBrand),
                updateBody(noBrand, "Name", id(category), UUID.randomUUID().toString())), 422, "BRAND_NOT_FOUND");

        // Renaming a brand writes an audit row and no event.
        JsonNode renamed = JSON.readTree(send("PUT", BASE + "/brands/" + id(brand), adminToken, etag(inactiveBrand),
                Map.of("name", "Renamed brand", "ownLabel", true)).body());
        assertThat(renamed.get("name").asString()).isEqualTo("Renamed brand");
        assertThat(auditActions("brand", id(brand))).containsExactly("CREATE", "DEACTIVATE", "UPDATE");
        assertProblem(send("POST", BASE + "/brands", adminToken, null, brandBody(code(brand))), 409, "CODE_TAKEN");
    }

    // ---------------------------------------------------------------- products

    @Test
    void createsAProductWithThreeVariantsWritingFourAuditRowsAndThreeEvents() throws Exception {
        JsonNode category = createCategory(null);
        JsonNode brand = createBrand();
        String code = newCode("KURTA");
        JsonNode product = createProduct(productBody(code, category, brand, "FINISHED", null, "PCS",
                List.of(variantBody("M", "BLUE"), variantBody("L", "BLUE"), variantBody(null, null))));

        assertThat(product.get("trackingMode").asString()).isEqualTo("NONE");
        assertThat(product.get("stockUom").asString()).isEqualTo("PCS");
        assertThat(product.get("salesUom").asString()).isEqualTo("PCS");
        List<String> skus = new ArrayList<>();
        product.get("variants").forEach(variant -> skus.add(variant.get("sku").asString()));
        assertThat(skus).containsExactly(code, code + "-BLUE-L", code + "-BLUE-M");

        assertThat(auditActions("product", id(product))).containsExactly("CREATE");
        List<String> variantIds = new ArrayList<>();
        product.get("variants").forEach(variant -> variantIds.add(variant.get("id").asString()));
        for (String variantId : variantIds) {
            assertThat(auditActions("variant", variantId)).containsExactly("CREATE");
        }
        List<JsonNode> events = variantEvents(id(product));
        assertThat(events).hasSize(3);
        JsonNode first = events.getFirst();
        assertThat(first.get("eventType").asString()).isEqualTo("catalog.variant.changed");
        assertThat(first.get("eventVersion").asInt()).isEqualTo(1);
        assertThat(first.get("producer").asString()).isNotBlank();
        JsonNode data = first.get("data");
        assertThat(data.get("product").get("code").asString()).isEqualTo(code);
        assertThat(data.get("product").get("categoryCode").asString()).isEqualTo(code(category));
        assertThat(data.get("product").get("brandCode").asString()).isEqualTo(code(brand));
        assertThat(data.get("product").get("stockUom").asString()).isEqualTo("PCS");
        assertThat(createdBy("product", id(product))).isEqualTo(admin);
    }

    @Test
    void trackingModeDefaultsFromTheCategoryAndMustMatchTheStockUnit() throws Exception {
        JsonNode rollCategory = createCategory(newCode("FAB"), null, "ROLL");
        JsonNode fabric = createProduct(productBody(newCode("SILK"), rollCategory, null, "FABRIC", null, "MTR", null));
        assertThat(fabric.get("trackingMode").asString()).isEqualTo("ROLL");

        assertProblem(send("POST", BASE + "/products", adminToken, null,
                productBody(newCode("SILK"), rollCategory, null, "FABRIC", null, "PCS", null)), 422, "TRACKING_MODE_UOM_MISMATCH");
        JsonNode plain = createCategory(null);
        assertProblem(send("POST", BASE + "/products", adminToken, null,
                productBody(newCode("SAREE"), plain, null, "FINISHED", "PIECE", "MTR", null)), 422, "TRACKING_MODE_UOM_MISMATCH");
        JsonNode saree = createProduct(productBody(newCode("SAREE"), plain, null, "FINISHED", "PIECE", "PCS", null));
        assertThat(saree.get("trackingMode").asString()).isEqualTo("PIECE");
        JsonNode lot = createProduct(productBody(newCode("TRIM"), plain, null, "TRIM", "LOT", "BDL", null));
        assertThat(lot.get("stockUom").asString()).isEqualTo("BDL");
        assertProblem(send("POST", BASE + "/products", adminToken, null,
                productBody(newCode("X"), plain, null, "FINISHED", null, "KG", null)), 422, "UOM_NOT_FOUND");
    }

    @Test
    void trackingModeItemTypeAndStockUnitCannotChange() throws Exception {
        JsonNode category = createCategory(null);
        JsonNode product = createProduct(productBody(newCode("P"), category, null, "FINISHED", "PIECE", "PCS", null));
        String path = BASE + "/products/" + id(product);

        Map<String, Object> sameValues = updateBody(product, "Same immutables", id(category), null);
        sameValues.put("trackingMode", "PIECE");
        sameValues.put("stockUom", "PCS");
        sameValues.put("itemType", "FINISHED");
        HttpResponse<String> repeated = send("PUT", path, adminToken, etag(product), sameValues);
        assertThat(repeated.statusCode()).as(repeated.body()).isEqualTo(200);
        JsonNode current = JSON.readTree(repeated.body());

        Map<String, Object> mode = updateBody(current, "x", id(category), null);
        mode.put("trackingMode", "NONE");
        assertProblem(send("PUT", path, adminToken, etag(current), mode), 409, "TRACKING_MODE_IMMUTABLE");
        Map<String, Object> unit = updateBody(current, "x", id(category), null);
        unit.put("stockUom", "MTR");
        assertProblem(send("PUT", path, adminToken, etag(current), unit), 409, "STOCK_UOM_IMMUTABLE");
        Map<String, Object> type = updateBody(current, "x", id(category), null);
        type.put("itemType", "TRIM");
        assertProblem(send("PUT", path, adminToken, etag(current), type), 409, "ITEM_TYPE_IMMUTABLE");
    }

    @Test
    void aSalesUnitNeedsAConversionToTheStockUnit() throws Exception {
        JsonNode category = createCategory(newCode("FAB"), null, "ROLL");
        JsonNode fabric = createProduct(productBody(newCode("COTTON"), category, null, "FABRIC", null, "MTR", null));
        String path = BASE + "/products/" + id(fabric);

        Map<String, Object> rollSales = updateBody(fabric, "Cotton", id(category), null);
        rollSales.put("purchaseUom", "ROLL");
        assertProblem(send("PUT", path, adminToken, etag(fabric), rollSales), 422, "UOM_CONVERSION_MISSING");

        Map<String, Object> onCreate = productBody(newCode("COTTON"), category, null, "FABRIC", null, "MTR", null);
        onCreate.put("purchaseUom", "ROLL");
        assertProblem(send("POST", BASE + "/products", adminToken, null, onCreate), 422, "UOM_CONVERSION_MISSING");

        // A conversion that starts tomorrow is not in effect yet.
        String tomorrow = LocalDate.now(BusinessCalendar.BUSINESS_ZONE).plusDays(1).toString();
        assertThat(send("POST", path + "/uom-conversions", adminToken, null,
                Map.of("fromUom", "ROLL", "toUom", "MTR", "factor", "40", "effectiveFrom", tomorrow)).statusCode()).isEqualTo(201);
        assertProblem(send("PUT", path, adminToken, etag(fabric), rollSales), 422, "UOM_CONVERSION_MISSING");

        HttpResponse<String> conversion = send("POST", path + "/uom-conversions", adminToken, null,
                Map.of("fromUom", "ROLL", "toUom", "MTR", "factor", "42.5"));
        assertThat(conversion.statusCode()).as(conversion.body()).isEqualTo(201);
        assertThat(JSON.readTree(conversion.body()).get("factor").decimalValue()).isEqualByComparingTo("42.5");
        assertProblem(send("POST", path + "/uom-conversions", adminToken, null,
                Map.of("fromUom", "ROLL", "toUom", "MTR", "factor", "41")), 409, "CONVERSION_EXISTS");
        assertProblem(send("POST", path + "/uom-conversions", adminToken, null,
                Map.of("fromUom", "MTR", "toUom", "MTR", "factor", "1")), 422, "UOM_CONVERSION_SAME_UNIT");
        assertProblem(send("POST", path + "/uom-conversions", adminToken, null,
                Map.of("fromUom", "ROLL", "toUom", "MTR", "factor", "0")), 400, "VALIDATION_FAILED");

        HttpResponse<String> accepted = send("PUT", path, adminToken, etag(fabric), rollSales);
        assertThat(accepted.statusCode()).as(accepted.body()).isEqualTo(200);
        JsonNode body = JSON.readTree(accepted.body());
        assertThat(body.get("purchaseUom").asString()).isEqualTo("ROLL");
        assertThat(body.get("conversions").size()).isEqualTo(2);
        assertThat(countRows("SELECT COUNT(*) FROM audit_log WHERE entity_type = 'uom_conversion' AND actor_id = UUID_TO_BIN(?)",
                admin.toString())).isEqualTo(2);
    }

    @Test
    void aProductNeedsAnActiveCategoryOnCreateAndChange() throws Exception {
        JsonNode active = createCategory(null);
        JsonNode inactive = createCategory(null);
        send("POST", BASE + "/categories/" + id(inactive) + ":deactivate", adminToken, etag(inactive), null);

        Map<String, Object> noCategory = productBody(newCode("P"), active, null, "FINISHED", null, "PCS", null);
        noCategory.remove("categoryId");
        assertProblem(send("POST", BASE + "/products", adminToken, null, noCategory), 400, "VALIDATION_FAILED");
        assertProblem(send("POST", BASE + "/products", adminToken, null,
                productBody(newCode("P"), inactive, null, "FINISHED", null, "PCS", null)), 409, "CATEGORY_INACTIVE");
        Map<String, Object> unknown = productBody(newCode("P"), active, null, "FINISHED", null, "PCS", null);
        unknown.put("categoryId", UUID.randomUUID().toString());
        assertProblem(send("POST", BASE + "/products", adminToken, null, unknown), 422, "CATEGORY_NOT_FOUND");

        JsonNode product = createProduct(productBody(newCode("P"), active, null, "FINISHED", null, "PCS", null));
        assertProblem(send("PUT", BASE + "/products/" + id(product), adminToken, etag(product),
                updateBody(product, "Moved", id(inactive), null)), 409, "CATEGORY_INACTIVE");

        Map<String, Object> useless = productBody(newCode("P"), active, null, "FINISHED", null, "PCS", null);
        useless.put("saleable", false);
        useless.put("purchasable", false);
        assertProblem(send("POST", BASE + "/products", adminToken, null, useless), 422, "PRODUCT_NEEDS_A_USE");
    }

    @Test
    void renamingAProductWritesOneEventPerVariantAndACategoryRenameWritesNone() throws Exception {
        JsonNode category = createCategory(null);
        JsonNode product = createProduct(productBody(newCode("P"), category, null, "FINISHED", null, "PCS",
                List.of(variantBody("S", null), variantBody("M", null))));
        assertThat(variantEvents(id(product))).hasSize(2);

        HttpResponse<String> renamed = send("PUT", BASE + "/products/" + id(product), adminToken, etag(product),
                updateBody(product, "A new name", id(category), null));
        assertThat(renamed.statusCode()).as(renamed.body()).isEqualTo(200);
        assertThat(renamed.headers().firstValue("ETag")).hasValue("\"1\"");
        List<JsonNode> events = variantEvents(id(product));
        assertThat(events).hasSize(4);
        assertThat(events.get(2).get("data").get("product").get("name").asString()).isEqualTo("A new name");
        assertThat(events.get(2).get("data").get("product").get("version").asInt()).isEqualTo(1);
        assertThat(auditActions("product", id(product))).containsExactly("CREATE", "UPDATE");

        // The same body again changes nothing: no audit row, no event, same version.
        HttpResponse<String> again = send("PUT", BASE + "/products/" + id(product), adminToken, "\"1\"",
                updateBody(product, "A new name", id(category), null));
        assertThat(again.headers().firstValue("ETag")).hasValue("\"1\"");
        assertThat(variantEvents(id(product))).hasSize(4);

        HttpResponse<String> categoryRename = send("PUT", BASE + "/categories/" + id(category), adminToken, etag(category),
                categoryUpdate("Renamed category", null));
        assertThat(categoryRename.statusCode()).as(categoryRename.body()).isEqualTo(200);
        assertThat(variantEvents(id(product))).hasSize(4);
    }

    @Test
    void deactivatingAProductLeavesTheVariantFlagsAndTheEventShowsBoth() throws Exception {
        JsonNode category = createCategory(null);
        JsonNode product = createProduct(productBody(newCode("P"), category, null, "FINISHED", null, "PCS",
                List.of(variantBody("M", null))));
        String variantId = product.get("variants").get(0).get("id").asString();

        JsonNode inactive = JSON.readTree(send("POST", BASE + "/products/" + id(product) + ":deactivate", adminToken,
                etag(product), null).body());
        assertThat(inactive.get("active").asBoolean()).isFalse();
        assertThat(inactive.get("variants").get(0).get("active").asBoolean()).isTrue();
        JsonNode event = variantEvents(id(product)).getLast().get("data");
        assertThat(event.get("variant").get("active").asBoolean()).isTrue();
        assertThat(event.get("product").get("active").asBoolean()).isFalse();

        // New variants and barcodes need an active product.
        assertProblem(send("POST", BASE + "/products/" + id(product) + "/variants", adminToken, null, variantBody("L", null)),
                409, "PRODUCT_INACTIVE");
        assertProblem(send("POST", BASE + "/variants/" + variantId + "/barcodes", adminToken, null,
                Map.of("barcodeType", "VARIANT")), 409, "PRODUCT_INACTIVE");

        JsonNode back = JSON.readTree(send("POST", BASE + "/products/" + id(product) + ":activate", adminToken,
                etag(inactive), null).body());
        assertThat(back.get("active").asBoolean()).isTrue();
        assertThat(auditActions("product", id(product))).containsExactly("CREATE", "DEACTIVATE", "ACTIVATE");
        assertThat(variantEvents(id(product))).hasSize(3);
    }

    @Test
    void refusesDuplicateCodesSkusAndSizeColourPairs() throws Exception {
        JsonNode category = createCategory(null);
        String code = newCode("P");
        JsonNode product = createProduct(productBody(code, category, null, "FINISHED", null, "PCS", List.of(variantBody("M", "RED"))));
        assertProblem(send("POST", BASE + "/products", adminToken, null,
                productBody(code, category, null, "FINISHED", null, "PCS", null)), 409, "CODE_TAKEN");

        String path = BASE + "/products/" + id(product) + "/variants";
        assertProblem(send("POST", path, adminToken, null, variantBody("M", "RED")), 409, "SKU_TAKEN");
        Map<String, Object> ownSku = variantBody("M", "RED");
        ownSku.put("sku", newCode("SKU"));
        assertProblem(send("POST", path, adminToken, null, ownSku), 409, "VARIANT_EXISTS");
        Map<String, Object> takenSku = variantBody("L", "RED");
        takenSku.put("sku", code + "-RED-M");
        assertProblem(send("POST", path, adminToken, null, takenSku), 409, "SKU_TAKEN");

        assertProblem(send("POST", BASE + "/products", adminToken, null, productBody(newCode("P"), category, null, "FINISHED",
                null, "PCS", List.of(variantBody("M", null), variantBody("M", null)))), 409, "SKU_TAKEN");

        Map<String, Object> longCode = productBody("A" + newCode("LONGCODE").substring(0, 15) + "XXXX", category, null,
                "FINISHED", null, "PCS", List.of(variantBody("XXXXXXXXXX", "COLOURCOLOURCOLOURCO")));
        assertProblem(send("POST", BASE + "/products", adminToken, null, longCode), 422, "SKU_TOO_LONG");

        HttpResponse<String> added = send("POST", path, adminToken, null, variantBody("L", "RED"));
        assertThat(added.statusCode()).as(added.body()).isEqualTo(201);
        assertThat(JSON.readTree(added.body()).get("sku").asString()).isEqualTo(code + "-RED-L");
    }

    @Test
    void parallelCreatesOfOneCodeLetExactlyOneWin() throws Exception {
        JsonNode category = createCategory(null);
        String code = newCode("RACE");
        int attempts = 6;
        CountDownLatch start = new CountDownLatch(1);
        List<Callable<Integer>> calls = new ArrayList<>();
        for (int i = 0; i < attempts; i++) {
            calls.add(() -> {
                start.await();
                return send("POST", BASE + "/products", adminToken, null,
                        productBody(code, category, null, "FINISHED", null, "PCS", List.of(variantBody(null, null)))).statusCode();
            });
        }
        List<Integer> statuses = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(attempts)) {
            List<Future<Integer>> futures = new ArrayList<>();
            for (Callable<Integer> call : calls) {
                futures.add(pool.submit(call));
            }
            start.countDown();
            for (Future<Integer> future : futures) {
                statuses.add(future.get());
            }
        }
        assertThat(statuses).containsOnly(201, 409);
        assertThat(statuses).filteredOn(status -> status == 201).hasSize(1);
        assertThat(countRows("SELECT COUNT(*) FROM product WHERE code = ?", code)).isEqualTo(1);
        assertThat(countRows("SELECT COUNT(*) FROM variant WHERE sku_code = ?", code)).isEqualTo(1);
    }

    @Test
    void theDatabaseRefusesDuplicateVariantsIncludingOnesWithNoSizeOrColour() throws Exception {
        JsonNode category = createCategory(null);
        JsonNode product = createProduct(productBody(newCode("P"), category, null, "FINISHED", null, "PCS",
                List.of(variantBody(null, null), variantBody("M", "RED"))));
        try (Connection connection = ServiceDatabase.connectAsRuntimeUser(SCHEMA)) {
            for (String where : List.of("size_code = '' AND colour_code = ''", "size_code = 'M' AND colour_code = 'RED'")) {
                try (PreparedStatement insert = connection.prepareStatement("""
                        INSERT INTO variant (id, product_id, sku_code, size_code, colour_code, is_active,
                                             created_at, created_by, updated_at, updated_by, version)
                        SELECT UUID_TO_BIN(UUID()), product_id, CONCAT('DUP-', LEFT(sku_code, 30)), size_code, colour_code, TRUE,
                               created_at, created_by, updated_at, updated_by, 0
                        FROM variant WHERE product_id = UUID_TO_BIN(?) AND\s""" + where)) {
                    insert.setString(1, id(product));
                    assertThatThrownBy(insert::executeUpdate).as(where).isInstanceOfSatisfying(SQLException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ER_DUP_ENTRY));
                }
            }
            try (Statement statement = connection.createStatement()) {
                assertThatThrownBy(() -> statement.executeUpdate(
                        "UPDATE variant SET mrp = 0 WHERE product_id = UUID_TO_BIN('" + id(product) + "')"))
                        .isInstanceOfSatisfying(SQLException.class,
                                e -> assertThat(e.getErrorCode()).isEqualTo(ER_CHECK_CONSTRAINT_VIOLATED));
                assertThatThrownBy(() -> statement.executeUpdate("UPDATE product SET is_saleable = FALSE, is_purchasable = FALSE, "
                        + "is_manufactured = FALSE WHERE id = UUID_TO_BIN('" + id(product) + "')"))
                        .isInstanceOfSatisfying(SQLException.class,
                                e -> assertThat(e.getErrorCode()).isEqualTo(ER_CHECK_CONSTRAINT_VIOLATED));
            }
        }
    }

    @Test
    void searchesProductsWithFiltersPagingAndSorting() throws Exception {
        String prefix = newPrefix();
        JsonNode category = createCategory(null);
        JsonNode brand = createBrand();
        createProduct(productBody(prefix + "-B", category, brand, "FINISHED", null, "PCS", null));
        createProduct(productBody(prefix + "-A", category, null, "FINISHED", "PIECE", "PCS", null));
        JsonNode c = createProduct(productBody(prefix + "-C", category, null, "TRIM", null, "BDL",
                List.of(variantBody("S", null), variantBody("M", null), variantBody("L", null))));

        JsonNode page = get(BASE + "/products?categoryId=" + id(category) + "&size=2");
        assertThat(page.get("totalItems").asLong()).isEqualTo(3);
        assertThat(page.get("totalPages").asInt()).isEqualTo(2);
        assertThat(codes(page)).containsExactly(prefix + "-A", prefix + "-B");
        assertThat(codes(get(BASE + "/products?categoryId=" + id(category) + "&size=2&page=1"))).containsExactly(prefix + "-C");
        assertThat(codes(get(BASE + "/products?brandId=" + id(brand)))).containsExactly(prefix + "-B");
        assertThat(codes(get(BASE + "/products?q=" + prefix + "&itemType=TRIM"))).containsExactly(prefix + "-C");
        assertThat(codes(get(BASE + "/products?q=" + prefix + "&trackingMode=PIECE"))).containsExactly(prefix + "-A");
        assertThat(get(BASE + "/products?q=" + prefix.toLowerCase(Locale.ROOT)).get("totalItems").asLong()).isEqualTo(3);
        assertThat(get(BASE + "/products?q=" + prefix + "&active=false").get("totalItems").asLong()).isZero();
        assertThat(get(BASE + "/products?q=%25").get("totalItems").asLong()).isZero();

        JsonNode variants = get(BASE + "/variants?productId=" + id(c) + "&size=2");
        assertThat(variants.get("totalItems").asLong()).isEqualTo(3);
        List<String> skus = new ArrayList<>();
        variants.get("items").forEach(item -> skus.add(item.get("sku").asString()));
        assertThat(skus).containsExactly(prefix + "-C-L", prefix + "-C-M");
        assertThat(get(BASE + "/variants?sku=" + prefix + "-C-S").get("totalItems").asLong()).isEqualTo(1);

        assertProblem(send("GET", BASE + "/products?size=201", adminToken, null, null), 400, "VALIDATION_FAILED");
        assertProblem(send("GET", BASE + "/variants?size=0", adminToken, null, null), 400, "VALIDATION_FAILED");
        assertProblem(send("GET", BASE + "/products?itemType=SHOES", adminToken, null, null), 400, "VALIDATION_FAILED");
        assertProblem(send("GET", BASE + "/products/" + UUID.randomUUID(), adminToken, null, null), 404, "PRODUCT_NOT_FOUND");
        assertProblem(send("GET", BASE + "/variants/" + UUID.randomUUID(), adminToken, null, null), 404, "VARIANT_NOT_FOUND");
    }

    // ---------------------------------------------------------------- variants

    @Test
    void variantUpdatesNeedIfMatchAndWriteAnEvent() throws Exception {
        JsonNode category = createCategory(null);
        JsonNode product = createProduct(productBody(newCode("P"), category, null, "FINISHED", null, "PCS",
                List.of(variantBody("M", null))));
        String path = BASE + "/variants/" + product.get("variants").get(0).get("id").asString();
        Map<String, Object> body = Map.of("mrp", "1299.00", "attributes", Map.of("fabric", "Cotton"));

        assertProblem(send("PUT", path, adminToken, null, body), 428, "PRECONDITION_REQUIRED");
        assertProblem(send("PUT", path, adminToken, "\"7\"", body), 412, "VERSION_MISMATCH");
        HttpResponse<String> updated = send("PUT", path, adminToken, "\"0\"", body);
        assertThat(updated.statusCode()).as(updated.body()).isEqualTo(200);
        JsonNode variant = JSON.readTree(updated.body());
        assertThat(variant.get("mrp").decimalValue()).isEqualByComparingTo("1299");
        assertThat(variant.get("attributes").get("fabric").asString()).isEqualTo("Cotton");
        assertThat(variant.get("version").asInt()).isEqualTo(1);
        assertProblem(send("PUT", path, adminToken, "\"0\"", body), 412, "VERSION_MISMATCH");

        JsonNode event = variantEvents(id(product)).getLast().get("data");
        assertThat(event.get("variant").get("mrp").decimalValue()).isEqualByComparingTo("1299");
        assertThat(event.get("variant").get("version").asInt()).isEqualTo(1);

        // Clearing the MRP is allowed (decision D8); zero is not.
        assertProblem(send("PUT", path, adminToken, "\"1\"", Map.of("mrp", "0")), 400, "VALIDATION_FAILED");
        JsonNode cleared = JSON.readTree(send("PUT", path, adminToken, "\"1\"", Map.of()).body());
        assertThat(cleared.has("mrp")).isFalse();
        assertThat(cleared.has("attributes")).isTrue();
        assertThat(cleared.get("attributes").size()).isZero();

        JsonNode inactive = JSON.readTree(send("POST", path + ":deactivate", adminToken, "\"2\"", null).body());
        assertThat(inactive.get("active").asBoolean()).isFalse();
        assertProblem(send("POST", path + "/barcodes", adminToken, null, Map.of("barcodeType", "VARIANT")), 409, "VARIANT_INACTIVE");
        assertThat(auditActions("variant", variant.get("id").asString())).containsExactly("CREATE", "UPDATE", "UPDATE", "DEACTIVATE");
        assertProblem(send("PUT", BASE + "/products/" + id(product), adminToken, null,
                updateBody(product, "x", id(category), null)), 428, "PRECONDITION_REQUIRED");
    }

    // ---------------------------------------------------------------- barcodes

    @Test
    void issuesEan13VariantBarcodesAndRegistersVendorCodes() throws Exception {
        JsonNode category = createCategory(null);
        JsonNode product = createProduct(productBody(newCode("P"), category, null, "FINISHED", null, "PCS",
                List.of(variantBody("M", "RED"))));
        JsonNode variant = product.get("variants").get(0);
        String path = BASE + "/variants/" + variant.get("id").asString() + "/barcodes";

        HttpResponse<String> issued = send("POST", path, adminToken, null, Map.of("barcodeType", "VARIANT"));
        assertThat(issued.statusCode()).as(issued.body()).isEqualTo(201);
        String code = JSON.readTree(issued.body()).get("code").asString();
        assertThat(code).matches("21[0-9]{11}");
        assertThat(Ean13.isValidGtin(code)).isTrue();
        HttpResponse<String> next = send("POST", path, adminToken, null, Map.of("barcodeType", "VARIANT"));
        assertThat(JSON.readTree(next.body()).get("code").asString()).isNotEqualTo(code);

        String vendor = "8" + String.format(Locale.ROOT, "%011d", ThreadLocalRandom.current().nextLong(100_000_000_000L));
        vendor = vendor + checkDigit(vendor);
        assertThat(send("POST", path, adminToken, null, Map.of("barcodeType", "VENDOR", "code", vendor)).statusCode()).isEqualTo(201);
        String vendorText = "VND-" + newPrefix().toLowerCase(Locale.ROOT);
        assertThat(send("POST", path, adminToken, null, Map.of("barcodeType", "VENDOR", "code", vendorText)).statusCode()).isEqualTo(201);

        assertProblem(send("POST", path, adminToken, null, Map.of("barcodeType", "VENDOR", "code", vendor)), 409, "BARCODE_TAKEN");
        assertProblem(send("POST", path, adminToken, null, Map.of("barcodeType", "VENDOR", "code", "2100000000012")),
                422, "BARCODE_RESERVED_RANGE");
        assertProblem(send("POST", path, adminToken, null, Map.of("barcodeType", "VENDOR", "code", "2200000000015")),
                422, "BARCODE_RESERVED_RANGE");
        String badCheck = vendor.substring(0, 12) + ((vendor.charAt(12) - '0' + 1) % 10);
        assertProblem(send("POST", path, adminToken, null, Map.of("barcodeType", "VENDOR", "code", badCheck)),
                422, "BARCODE_CHECK_DIGIT_INVALID");
        assertProblem(send("POST", path, adminToken, null, Map.of("barcodeType", "VENDOR")), 422, "BARCODE_CODE_REQUIRED");
        assertProblem(send("POST", path, adminToken, null, Map.of("barcodeType", "VARIANT", "code", "ABC")), 422, "BARCODE_CODE_NOT_ALLOWED");
        assertProblem(send("POST", path, adminToken, null, Map.of("barcodeType", "VENDOR", "code", "has space")), 400, "VALIDATION_FAILED");

        JsonNode lookup = get(BASE + "/barcodes/" + code);
        assertThat(lookup.get("variant").get("sku").asString()).isEqualTo(variant.get("sku").asString());
        assertThat(lookup.get("product").get("code").asString()).isEqualTo(code(product));
        assertThat(get(BASE + "/barcodes/" + vendorText).get("barcodeType").asString()).isEqualTo("VENDOR");
        assertProblem(send("GET", BASE + "/barcodes/NOPE-" + newPrefix(), adminToken, null, null), 404, "BARCODE_NOT_FOUND");

        // Each barcode change bumps the variant version and writes an event with the active codes.
        JsonNode read = get(BASE + "/variants/" + variant.get("id").asString());
        assertThat(read.get("version").asInt()).isEqualTo(4);
        assertThat(read.get("barcodes").size()).isEqualTo(4);
        JsonNode last = variantEvents(id(product)).getLast().get("data").get("variant");
        assertThat(last.get("version").asInt()).isEqualTo(4);
        assertThat(last.get("barcodes").size()).isEqualTo(4);
        assertThat(variantEvents(id(product))).hasSize(5);
    }

    @Test
    void aDeactivatedBarcodeIsNeverReactivatedOrReissued() throws Exception {
        JsonNode category = createCategory(null);
        JsonNode product = createProduct(productBody(newCode("P"), category, null, "FINISHED", null, "PCS",
                List.of(variantBody("M", null), variantBody("L", null))));
        String first = product.get("variants").get(0).get("id").asString();
        String second = product.get("variants").get(1).get("id").asString();
        JsonNode barcode = JSON.readTree(send("POST", BASE + "/variants/" + first + "/barcodes", adminToken, null,
                Map.of("barcodeType", "VARIANT")).body());
        String code = barcode.get("code").asString();
        String vendor = "VEND-" + newPrefix();
        send("POST", BASE + "/variants/" + first + "/barcodes", adminToken, null, Map.of("barcodeType", "VENDOR", "code", vendor));

        assertProblem(send("POST", BASE + "/barcodes/" + code + ":deactivate", adminToken, null, null), 428, "PRECONDITION_REQUIRED");
        JsonNode inactive = JSON.readTree(send("POST", BASE + "/barcodes/" + code + ":deactivate", adminToken, etag(barcode), null).body());
        assertThat(inactive.get("active").asBoolean()).isFalse();
        assertThat(auditActions("barcode", barcode.get("id").asString())).containsExactly("CREATE", "DEACTIVATE");
        JsonNode event = variantEvents(id(product)).getLast().get("data").get("variant");
        List<String> active = new ArrayList<>();
        event.get("barcodes").forEach(value -> active.add(value.asString()));
        assertThat(active).containsExactly(vendor);

        assertProblem(send("POST", BASE + "/barcodes/" + code + ":activate", adminToken, null, null), 409, "BARCODE_RETIRED");
        send("POST", BASE + "/barcodes/" + vendor + ":deactivate", adminToken, "\"0\"", null);
        assertProblem(send("POST", BASE + "/variants/" + second + "/barcodes", adminToken, null,
                Map.of("barcodeType", "VENDOR", "code", vendor)), 409, "BARCODE_TAKEN");
        assertThat(get(BASE + "/barcodes/" + code).get("active").asBoolean()).isFalse();
    }

    // ---------------------------------------------------------------- database guarantees

    @Test
    void theDatabaseKeepsIssuedAndEnteredBarcodesInTheirRanges() throws Exception {
        JsonNode category = createCategory(null);
        JsonNode product = createProduct(productBody(newCode("P"), category, null, "FINISHED", null, "PCS", List.of(variantBody(null, null))));
        String variantId = product.get("variants").get(0).get("id").asString();
        try (Connection connection = ServiceDatabase.connectAsRuntimeUser(SCHEMA)) {
            for (String row : List.of("'2299999999999', 'VENDOR'", "'2199999999999', 'VENDOR'", "'ABC', 'VARIANT'")) {
                try (PreparedStatement insert = connection.prepareStatement(
                        "INSERT INTO barcode (id, code, barcode_type, variant_id, is_active, created_at, created_by, updated_at, "
                                + "updated_by, version) SELECT UUID_TO_BIN(UUID()), " + row + ", id, TRUE, created_at, created_by, "
                                + "updated_at, updated_by, 0 FROM variant WHERE id = UUID_TO_BIN(?)")) {
                    insert.setString(1, variantId);
                    assertThatThrownBy(insert::executeUpdate).as(row).isInstanceOfSatisfying(SQLException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ER_CHECK_CONSTRAINT_VIOLATED));
                }
            }
        }
    }

    @Test
    void runtimeUserCannotDeleteOrAlterCatalogTablesOrChangeUnitsAndConversions() throws Exception {
        List<String> tables = List.of("uom", "category", "brand", "product", "variant", "barcode", "barcode_counter", "uom_conversion");
        try (Connection connection = ServiceDatabase.connectAsRuntimeUser(SCHEMA)) {
            for (String table : tables) {
                assertDenied(connection, "DELETE FROM " + table, table);
                assertDenied(connection, "ALTER TABLE " + table + " ADD COLUMN x INT", table);
            }
            assertDenied(connection, "UPDATE uom SET decimals_allowed = 0", "uom");
            assertDenied(connection, "INSERT INTO uom (id, code, name, decimals_allowed, is_active, created_at, created_by, "
                    + "updated_at, updated_by, version) VALUES (UUID_TO_BIN(UUID()), 'KG', 'Kilogram', 3, TRUE, UTC_TIMESTAMP(6), "
                    + "UUID_TO_BIN(UUID()), UTC_TIMESTAMP(6), UUID_TO_BIN(UUID()), 0)", "uom");
            assertDenied(connection, "UPDATE uom_conversion SET factor = 2", "uom_conversion");
            assertDenied(connection, "INSERT INTO barcode_counter (prefix, next_value, updated_at) VALUES ('22', 1, UTC_TIMESTAMP(6))",
                    "barcode_counter");
        }
    }

    // ---------------------------------------------------------------- helpers

    private JsonNode createCategory(JsonNode parent) throws Exception {
        return createCategory(newCode("CAT"), parent);
    }

    private JsonNode createCategory(String code, JsonNode parent) throws Exception {
        return created(send("POST", BASE + "/categories", adminToken, null, categoryBody(code, parent)));
    }

    private JsonNode createCategory(String code, JsonNode parent, String trackingMode) throws Exception {
        Map<String, Object> body = categoryBody(code, parent);
        body.put("defaultTrackingMode", trackingMode);
        return created(send("POST", BASE + "/categories", adminToken, null, body));
    }

    private JsonNode createBrand() throws Exception {
        return created(send("POST", BASE + "/brands", adminToken, null, brandBody(newCode("BR"))));
    }

    private JsonNode createProduct(Map<String, Object> body) throws Exception {
        return created(send("POST", BASE + "/products", adminToken, null, body));
    }

    private static JsonNode created(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return JSON.readTree(response.body());
    }

    private JsonNode get(String path) throws Exception {
        HttpResponse<String> response = send("GET", path, adminToken, null, null);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private static Map<String, Object> categoryBody(String code, JsonNode parent) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", code);
        body.put("name", "Category " + code);
        body.put("parentId", parent == null ? null : id(parent));
        return body;
    }

    private static Map<String, Object> categoryUpdate(String name, String parentId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("parentId", parentId);
        body.put("defaultTrackingMode", "NONE");
        body.put("returnsAllowed", true);
        return body;
    }

    private static Map<String, Object> brandBody(String code) {
        return Map.of("code", code, "name", "Brand " + code, "ownLabel", false);
    }

    private static Map<String, Object> productBody(String code, JsonNode category, JsonNode brand, String itemType,
                                                   String trackingMode, String stockUom, List<Map<String, Object>> variants) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", code);
        body.put("name", "Product " + code);
        body.put("categoryId", id(category));
        body.put("brandId", brand == null ? null : id(brand));
        body.put("itemType", itemType);
        body.put("trackingMode", trackingMode);
        body.put("stockUom", stockUom);
        body.put("saleable", true);
        body.put("purchasable", true);
        body.put("manufactured", false);
        body.put("variants", variants);
        return body;
    }

    /** A full PUT body built from a product as read, with a new name, category and brand. */
    private static Map<String, Object> updateBody(JsonNode product, String name, String categoryId, String brandId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("categoryId", categoryId);
        body.put("brandId", brandId);
        body.put("salesUom", product.get("salesUom").asString());
        body.put("purchaseUom", product.get("purchaseUom").asString());
        body.put("saleable", product.get("saleable").asBoolean());
        body.put("purchasable", product.get("purchasable").asBoolean());
        body.put("manufactured", product.get("manufactured").asBoolean());
        return body;
    }

    private static Map<String, Object> variantBody(String size, String colour) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("sizeCode", size);
        body.put("colourCode", colour);
        return body;
    }

    private static String id(JsonNode resource) {
        return resource.get("id").asString();
    }

    private static String code(JsonNode resource) {
        return resource.get("code").asString();
    }

    private static String etag(JsonNode resource) {
        return "\"" + resource.get("version").asInt() + "\"";
    }

    private static List<String> codes(JsonNode page) {
        List<String> codes = new ArrayList<>();
        page.get("items").forEach(item -> codes.add(item.get("code").asString()));
        return codes;
    }

    private static String newCode(String prefix) {
        // Always six characters: a short random part made SKU-length checks in these tests fail now and then.
        String random = Long.toString(ThreadLocalRandom.current().nextLong(36L * 36 * 36 * 36 * 36 * 36), 36).toUpperCase(Locale.ROOT);
        return prefix + "-" + "0".repeat(6 - random.length()) + random;
    }

    private static String newPrefix() {
        return "Z" + Integer.toString(ThreadLocalRandom.current().nextInt(1_000_000, 9_999_999), 36).toUpperCase(Locale.ROOT);
    }

    private static int checkDigit(String body) {
        int sum = 0;
        for (int i = 0; i < body.length(); i++) {
            int digit = body.charAt(body.length() - 1 - i) - '0';
            sum += i % 2 == 0 ? digit * 3 : digit;
        }
        return (10 - sum % 10) % 10;
    }

    private static void assertProblem(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("application/problem+json"));
        assertThat(JSON.readTree(response.body()).get("code").asString()).isEqualTo(code);
    }

    private static void assertDenied(Connection connection, String sql, String table) {
        assertThatThrownBy(() -> {
            try (Statement statement = connection.createStatement()) {
                statement.executeUpdate(sql);
            }
        }).as(table + ": " + sql).isInstanceOfSatisfying(SQLException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(ER_TABLEACCESS_DENIED));
    }

    private HttpResponse<String> send(String method, String path, String token, String ifMatch, Object body) throws Exception {
        String port = environment.getRequiredProperty("local.server.port");
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(20));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        if (ifMatch != null) {
            request.header("If-Match", ifMatch);
        }
        if (body == null) {
            request.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            request.header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static List<String> auditActions(String entityType, String entityId) throws SQLException {
        List<String> actions = new ArrayList<>();
        try (Connection connection = ServiceDatabase.connectAsRuntimeUser(SCHEMA);
             PreparedStatement query = connection.prepareStatement(
                     "SELECT action FROM audit_log WHERE entity_type = ? AND entity_id = UUID_TO_BIN(?) ORDER BY id")) {
            query.setString(1, entityType);
            query.setString(2, entityId);
            try (ResultSet rs = query.executeQuery()) {
                while (rs.next()) {
                    actions.add(rs.getString(1));
                }
            }
        }
        return actions;
    }

    private static UUID createdBy(String table, String id) throws SQLException {
        try (Connection connection = ServiceDatabase.connectAsRuntimeUser(SCHEMA);
             PreparedStatement query = connection.prepareStatement(
                     "SELECT BIN_TO_UUID(created_by) FROM " + table + " WHERE id = UUID_TO_BIN(?)")) {
            query.setString(1, id);
            try (ResultSet rs = query.executeQuery()) {
                assertThat(rs.next()).isTrue();
                return UUID.fromString(rs.getString(1));
            }
        }
    }

    /** Envelopes of every variant event of one product, oldest first. */
    private static List<JsonNode> variantEvents(String productId) throws SQLException {
        List<JsonNode> events = new ArrayList<>();
        try (Connection connection = ServiceDatabase.connectAsRuntimeUser(SCHEMA);
             PreparedStatement query = connection.prepareStatement("""
                     SELECT payload FROM outbox_event
                     WHERE aggregate_type = 'variant'
                       AND JSON_UNQUOTE(JSON_EXTRACT(payload, '$.data.product.id')) = ?
                     ORDER BY id""")) {
            query.setString(1, productId);
            try (ResultSet rs = query.executeQuery()) {
                while (rs.next()) {
                    events.add(JSON.readTree(rs.getString(1)));
                }
            }
        }
        return events;
    }

    private static long countRows(String sql, String... params) throws SQLException {
        try (Connection connection = ServiceDatabase.connectAsRuntimeUser(SCHEMA);
             PreparedStatement query = connection.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                query.setString(i + 1, params[i]);
            }
            try (ResultSet rs = query.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }
}
