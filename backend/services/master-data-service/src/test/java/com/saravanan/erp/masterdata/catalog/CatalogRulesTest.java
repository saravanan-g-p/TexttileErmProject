package com.saravanan.erp.masterdata.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import com.saravanan.erp.masterdata.catalog.product.ProductDtos.CreateProductRequest;
import com.saravanan.erp.masterdata.catalog.product.ProductDtos.NewVariantRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class CatalogRulesTest {

    private static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void codesSizesColoursAndSkusFollowTheirPatterns() {
        assertMatches(CatalogRules.CODE_PATTERN, "SAREE-KANJI-01", "A", "12345678901234567890");
        assertRejects(CatalogRules.CODE_PATTERN, "", "-SAREE", "saree", "SAREE 01", "123456789012345678901");

        assertMatches(CatalogRules.SIZE_PATTERN, "M", "XL", "42", "5.5", "FREE-SIZE");
        assertRejects(CatalogRules.SIZE_PATTERN, "", ".5", "xl", "12345678901");

        assertMatches(CatalogRules.COLOUR_PATTERN, "MAROON", "RED-GOLD");
        assertRejects(CatalogRules.COLOUR_PATTERN, "Maroon", "RED GOLD", "RED.GOLD");

        assertMatches(CatalogRules.SKU_PATTERN, "SAREE-KANJI-01-MAROON", "KURTA-BLUE-5.5", "A".repeat(40));
        assertRejects(CatalogRules.SKU_PATTERN, "A".repeat(41), "sku", "-SKU");

        assertMatches(CatalogRules.VENDOR_BARCODE_PATTERN, "8901234567890", "ABC-123_x.9", "a");
        assertRejects(CatalogRules.VENDOR_BARCODE_PATTERN, "", "with space", "a/b", "x:deactivate", "A".repeat(31));
    }

    @Test
    void derivesTheSkuFromProductColourAndSizeSkippingEmptyParts() {
        assertThat(CatalogRules.deriveSku("KURTA-01", "BLUE", "XL")).isEqualTo("KURTA-01-BLUE-XL");
        assertThat(CatalogRules.deriveSku("KURTA-01", "", "XL")).isEqualTo("KURTA-01-XL");
        assertThat(CatalogRules.deriveSku("KURTA-01", "BLUE", null)).isEqualTo("KURTA-01-BLUE");
        assertThat(CatalogRules.deriveSku("SILK-ROLL", "", "")).isEqualTo("SILK-ROLL");
    }

    @Test
    void aDerivedSkuCanExceedTheLimitAndIsThenRefusedByTheService() {
        String sku = CatalogRules.deriveSku("A".repeat(20), "B".repeat(20), "C".repeat(10));
        assertThat(sku).hasSize(52);
        assertThat(sku.length()).isGreaterThan(CatalogRules.SKU_MAX);
        assertThat(CatalogRules.deriveSku("A".repeat(20), "B".repeat(9), "C".repeat(9))).hasSize(40);
    }

    @Test
    void rollNeedsMetresAndPieceNeedsPieces() {
        assertThat(TrackingMode.ROLL.allowsStockUom("MTR")).isTrue();
        assertThat(TrackingMode.ROLL.allowsStockUom("PCS")).isFalse();
        assertThat(TrackingMode.PIECE.allowsStockUom("PCS")).isTrue();
        assertThat(TrackingMode.PIECE.allowsStockUom("MTR")).isFalse();
        for (String unit : List.of("MTR", "PCS", "ROLL", "BDL")) {
            assertThat(TrackingMode.NONE.allowsStockUom(unit)).isTrue();
            assertThat(TrackingMode.LOT.allowsStockUom(unit)).isTrue();
        }
    }

    @Test
    void aProductNeedsAtLeastOneUse() {
        assertThat(CatalogRules.hasAUse(false, false, false)).isFalse();
        assertThat(CatalogRules.hasAUse(true, false, false)).isTrue();
        assertThat(CatalogRules.hasAUse(false, true, false)).isTrue();
        assertThat(CatalogRules.hasAUse(false, false, true)).isTrue();
    }

    @Test
    void variantRequestsLimitMrpAndAttributes() {
        assertThat(violations(new NewVariantRequest(null, "M", "RED", new BigDecimal("1299.00"), Map.of("fabric", "Silk")))).isEmpty();
        assertThat(violations(new NewVariantRequest(null, null, null, null, null))).isEmpty();

        assertThat(violations(new NewVariantRequest(null, null, null, BigDecimal.ZERO, null))).containsExactly("mrp");
        assertThat(violations(new NewVariantRequest(null, null, null, new BigDecimal("-1"), null))).containsExactly("mrp");
        assertThat(violations(new NewVariantRequest(null, null, null, new BigDecimal("10.005"), null))).containsExactly("mrp");

        Map<String, String> tooMany = new HashMap<>();
        for (int i = 0; i <= CatalogRules.MAX_ATTRIBUTES; i++) {
            tooMany.put("key" + i, "value");
        }
        assertThat(violations(new NewVariantRequest(null, null, null, null, tooMany))).containsExactly("attributes");
        assertThat(violations(new NewVariantRequest(null, null, null, null, Map.of("1bad", "x")))).hasSize(1);
        assertThat(violations(new NewVariantRequest(null, null, null, null, Map.of("work", "x".repeat(201))))).hasSize(1);
        assertThat(violations(new NewVariantRequest(null, "m", null, null, null))).containsExactly("sizeCode");
    }

    @Test
    void productRequestsNeedACategoryAndLimitTheirFirstVariants() {
        CreateProductRequest noCategory = new CreateProductRequest("P-1", "Product", null, null, ItemType.FINISHED, null,
                "PCS", null, null, true, false, false, null);
        assertThat(violations(noCategory)).containsExactly("categoryId");

        List<NewVariantRequest> tooMany = IntStream.rangeClosed(0, CatalogRules.MAX_VARIANTS_PER_PRODUCT)
                .mapToObj(i -> new NewVariantRequest(null, "S" + i, null, null, null)).toList();
        CreateProductRequest crowded = new CreateProductRequest("P-1", "Product", UUID.randomUUID(), null, ItemType.FINISHED,
                null, "PCS", null, null, true, false, false, tooMany);
        assertThat(violations(crowded)).containsExactly("variants");

        CreateProductRequest blankName = new CreateProductRequest("P-1", "  ", UUID.randomUUID(), null, ItemType.FINISHED,
                null, "PCS", null, null, true, false, false, null);
        assertThat(violations(blankName)).containsExactly("name");
    }

    private static List<String> violations(Object request) {
        Set<ConstraintViolation<Object>> violations = VALIDATOR.validate(request);
        return violations.stream().map(v -> v.getPropertyPath().toString().replaceAll("[\\[<].*$", "")).distinct().toList();
    }

    private static void assertMatches(String regex, String... values) {
        Pattern pattern = Pattern.compile(regex);
        for (String value : values) {
            assertThat(pattern.matcher(value).matches()).as(value).isTrue();
        }
    }

    private static void assertRejects(String regex, String... values) {
        Pattern pattern = Pattern.compile(regex);
        for (String value : values) {
            assertThat(pattern.matcher(value).matches()).as(value).isFalse();
        }
    }
}
