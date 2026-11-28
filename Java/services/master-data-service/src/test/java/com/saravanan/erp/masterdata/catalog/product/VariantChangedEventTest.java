package com.saravanan.erp.masterdata.catalog.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.saravanan.erp.masterdata.catalog.ItemType;
import com.saravanan.erp.masterdata.catalog.TrackingMode;
import com.saravanan.erp.platform.outbox.OutboxEvent;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class VariantChangedEventTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final UUID actor = UUID.randomUUID();
    private final UUID mtr = UUID.randomUUID();
    private final UUID roll = UUID.randomUUID();
    private final UUID category = UUID.randomUUID();
    private final UUID brand = UUID.randomUUID();
    private final Map<UUID, String> uomCodes = Map.of(mtr, "MTR", roll, "ROLL");

    @Test
    void carriesTheVariantTheProductAndTheActiveBarcodes() {
        Product product = new Product(UUID.randomUUID(), "SILK-01", ItemType.FABRIC, TrackingMode.ROLL, mtr,
                new Product.Details("Kanchipuram silk", category, brand, mtr, roll, true, true, false), actor, Instant.now());
        Variant variant = new Variant(UUID.randomUUID(), product.getId(), "SILK-01-MAROON", "", "MAROON",
                Map.of("weave", "Korvai"), new BigDecimal("1450.5"), actor, Instant.now());

        OutboxEvent event = VariantChangedEvent.of(variant, List.of("2100000000012"),
                VariantChangedEvent.productPart(product, "FABRIC-SILK", "OWN", uomCodes));

        assertThat(event.eventType()).isEqualTo("catalog.variant.changed");
        assertThat(event.eventVersion()).isEqualTo(1);
        assertThat(event.aggregateType()).isEqualTo("variant");
        assertThat(event.aggregateId()).isEqualTo(variant.getId());
        assertThat(event.partitionKey()).isEqualTo(variant.getId().toString());

        JsonNode data = JSON.valueToTree(event.data());
        JsonNode v = data.get("variant");
        assertThat(v.get("sku").asString()).isEqualTo("SILK-01-MAROON");
        assertThat(v.get("sizeCode").isNull()).isTrue();
        assertThat(v.get("colourCode").asString()).isEqualTo("MAROON");
        assertThat(v.get("attributes").get("weave").asString()).isEqualTo("Korvai");
        assertThat(v.get("mrp").decimalValue()).isEqualByComparingTo("1450.50");
        assertThat(v.get("active").asBoolean()).isTrue();
        assertThat(v.get("version").asInt()).isZero();
        assertThat(v.get("barcodes").get(0).asString()).isEqualTo("2100000000012");

        JsonNode p = data.get("product");
        assertThat(p.get("code").asString()).isEqualTo("SILK-01");
        assertThat(p.get("itemType").asString()).isEqualTo("FABRIC");
        assertThat(p.get("trackingMode").asString()).isEqualTo("ROLL");
        assertThat(p.get("stockUom").asString()).isEqualTo("MTR");
        assertThat(p.get("salesUom").asString()).isEqualTo("MTR");
        assertThat(p.get("purchaseUom").asString()).isEqualTo("ROLL");
        assertThat(p.get("saleable").asBoolean()).isTrue();
        assertThat(p.get("manufactured").asBoolean()).isFalse();
        assertThat(p.get("categoryCode").asString()).isEqualTo("FABRIC-SILK");
        assertThat(p.get("brandCode").asString()).isEqualTo("OWN");
        assertThat(p.get("active").asBoolean()).isTrue();
    }

    @Test
    void showsBothFlagsWhenOnlyTheProductIsInactive() {
        Product product = new Product(UUID.randomUUID(), "KURTA-01", ItemType.FINISHED, TrackingMode.NONE, mtr,
                new Product.Details("Kurta", category, null, mtr, mtr, true, false, false), actor, Instant.now());
        product.setActive(false, actor, Instant.now());
        Variant variant = new Variant(UUID.randomUUID(), product.getId(), "KURTA-01", null, null, null, null, actor, Instant.now());

        JsonNode data = JSON.valueToTree(VariantChangedEvent.of(variant, List.of(),
                VariantChangedEvent.productPart(product, "KURTA", null, uomCodes)).data());
        assertThat(data.get("variant").get("active").asBoolean()).isTrue();
        assertThat(data.get("product").get("active").asBoolean()).isFalse();
        assertThat(data.get("product").get("brandId").isNull()).isTrue();
        assertThat(data.get("variant").get("barcodes").size()).isZero();
        assertThat(data.get("variant").get("mrp").isNull()).isTrue();
    }

    @Test
    void refusesAVariantOfAnotherProduct() {
        Product product = new Product(UUID.randomUUID(), "P-1", ItemType.FINISHED, TrackingMode.NONE, mtr,
                new Product.Details("P", category, null, mtr, mtr, true, false, false), actor, Instant.now());
        Variant stranger = new Variant(UUID.randomUUID(), UUID.randomUUID(), "X", "", "", null, null, actor, Instant.now());
        assertThatThrownBy(() -> VariantChangedEvent.of(stranger, List.of(),
                VariantChangedEvent.productPart(product, "C", null, uomCodes))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void productDetailsNeedAUse() {
        assertThatThrownBy(() -> new Product.Details("P", category, null, mtr, mtr, false, false, false))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
