package com.saravanan.erp.inventorysales.stock;

import com.saravanan.erp.platform.events.EventDispatcher;
import com.saravanan.erp.platform.events.EventEnvelope;
import com.saravanan.erp.platform.id.UuidV7;
import com.saravanan.erp.platform.test.ApiClient;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/** Feeds master-data events into the service the way the event pipeline does, for tests. */
public final class InventoryFixtures {

    private final EventDispatcher dispatcher;

    public InventoryFixtures(EventDispatcher dispatcher) {
        this.dispatcher = dispatcher;
    }

    public record Site(UUID id, String code, UUID quarantine, UUID transit, UUID damaged) {
    }

    public void send(String type, Object data) {
        dispatcher.dispatch(new EventEnvelope(UuidV7.generate(), type, 1, Instant.now(), "master-data-service", null,
                ApiClient.JSON.valueToTree(data)));
    }

    public Site site(String type) {
        UUID site = UuidV7.generate();
        UUID entity = UuidV7.generate();
        String code = "S" + ThreadLocalRandom.current().nextInt(1_000_000);
        location(site, code, type, null, site, entity, 0);
        UUID quarantine = UuidV7.generate();
        UUID transit = UuidV7.generate();
        UUID damaged = UuidV7.generate();
        location(quarantine, "QUARANTINE-" + code, "QUARANTINE", site, site, entity, 0);
        location(transit, "TRANSIT-" + code, "IN_TRANSIT", site, site, entity, 0);
        location(damaged, "DAMAGED-" + code, "DAMAGED", site, site, entity, 0);
        return new Site(site, code, quarantine, transit, damaged);
    }

    public void location(UUID id, String code, String type, UUID parent, UUID site, UUID entity, int version) {
        Map<String, Object> data = new HashMap<>();
        data.put("locationId", id);
        data.put("code", code);
        data.put("name", code + " name");
        data.put("locationType", type);
        data.put("parentLocationId", parent);
        data.put("siteLocationId", site);
        data.put("legalEntityId", entity);
        data.put("stateCode", "33");
        data.put("stockHolding", true);
        data.put("active", true);
        data.put("version", version);
        send("org.location.changed", data);
    }

    /** A variant of a new product; tracking NONE, ROLL, PIECE or LOT. */
    public UUID variant(String tracking, BigDecimal mrp, List<String> barcodes) {
        UUID id = UuidV7.generate();
        variant(id, UuidV7.generate(), "SKU" + ThreadLocalRandom.current().nextInt(10_000_000), tracking, mrp, barcodes, 0, 0, "Item");
        return id;
    }

    public void variant(UUID id, UUID productId, String sku, String tracking, BigDecimal mrp, List<String> barcodes,
                        int variantVersion, int productVersion, String productName) {
        Map<String, Object> variant = new HashMap<>();
        variant.put("id", id);
        variant.put("sku", sku);
        variant.put("colourCode", "RED");
        variant.put("mrp", mrp);
        variant.put("active", true);
        variant.put("version", variantVersion);
        variant.put("barcodes", barcodes);
        Map<String, Object> product = new HashMap<>();
        product.put("id", productId);
        product.put("code", "P" + sku);
        product.put("name", productName);
        product.put("itemType", "ROLL".equals(tracking) ? "FABRIC" : "FINISHED");
        product.put("trackingMode", tracking);
        product.put("stockUom", "ROLL".equals(tracking) ? "MTR" : "PCS");
        product.put("saleable", true);
        product.put("active", true);
        product.put("version", productVersion);
        product.put("categoryId", UuidV7.generate());
        product.put("categoryCode", "SAREE");
        send("catalog.variant.changed", Map.of("variant", variant, "product", product));
    }
}
