package com.saravanan.erp.masterdata.catalog.product;

import com.saravanan.erp.masterdata.catalog.barcode.Barcode;
import com.saravanan.erp.masterdata.catalog.barcode.BarcodeRepository;
import com.saravanan.erp.masterdata.catalog.brand.Brand;
import com.saravanan.erp.masterdata.catalog.brand.BrandRepository;
import com.saravanan.erp.masterdata.catalog.category.CategoryRepository;
import com.saravanan.erp.masterdata.catalog.product.VariantChangedEvent.ProductPart;
import com.saravanan.erp.masterdata.catalog.uom.Uom;
import com.saravanan.erp.masterdata.catalog.uom.Uoms;
import com.saravanan.erp.platform.outbox.OutboxWriter;
import com.saravanan.erp.platform.web.CorrelationId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes {@code catalog.variant.changed.v1} rows in the caller's transaction. Callers flush first, so the
 * versions in the event are the ones just written.
 */
@Component
public class VariantEvents {

    private final CategoryRepository categories;
    private final BrandRepository brands;
    private final BarcodeRepository barcodes;
    private final Uoms uoms;
    private final OutboxWriter outbox;

    public VariantEvents(CategoryRepository categories, BrandRepository brands, BarcodeRepository barcodes, Uoms uoms,
                         OutboxWriter outbox) {
        this.categories = categories;
        this.brands = brands;
        this.barcodes = barcodes;
        this.uoms = uoms;
        this.outbox = outbox;
    }

    /** One event per given variant of {@code product}. Barcodes for all of them are read in one query. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void changed(Product product, List<Variant> variants) {
        if (variants.isEmpty()) {
            return;
        }
        ProductPart productPart = productPart(product);
        Map<UUID, List<String>> activeCodes = barcodes
                .findByVariantIdInAndActiveTrueOrderByCodeAsc(variants.stream().map(Variant::getId).toList()).stream()
                .collect(Collectors.groupingBy(Barcode::getVariantId, Collectors.mapping(Barcode::getCode, Collectors.toList())));
        String correlationId = CorrelationId.current();
        for (Variant variant : variants) {
            outbox.append(VariantChangedEvent.of(variant, activeCodes.getOrDefault(variant.getId(), List.of()), productPart),
                    correlationId);
        }
    }

    private ProductPart productPart(Product product) {
        String categoryCode = categories.findById(product.getCategoryId()).orElseThrow().getCode();
        String brandCode = product.getBrandId() == null ? null
                : brands.findById(product.getBrandId()).map(Brand::getCode).orElseThrow();
        Map<UUID, String> uomCodes = uoms.byId().values().stream().collect(Collectors.toMap(Uom::getId, Uom::getCode));
        return VariantChangedEvent.productPart(product, categoryCode, brandCode, uomCodes);
    }
}
