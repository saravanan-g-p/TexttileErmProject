package com.saravanan.erp.masterdata.catalog.product;

import static com.saravanan.erp.masterdata.catalog.CatalogPermissions.MANAGE_PRODUCT;

import com.saravanan.erp.masterdata.catalog.ItemType;
import com.saravanan.erp.masterdata.catalog.TrackingMode;
import com.saravanan.erp.masterdata.catalog.product.ProductDtos.ConversionResponse;
import com.saravanan.erp.masterdata.catalog.product.ProductDtos.CreateConversionRequest;
import com.saravanan.erp.masterdata.catalog.product.ProductDtos.CreateProductRequest;
import com.saravanan.erp.masterdata.catalog.product.ProductDtos.NewVariantRequest;
import com.saravanan.erp.masterdata.catalog.product.ProductDtos.ProductResponse;
import com.saravanan.erp.masterdata.catalog.product.ProductDtos.UpdateProductRequest;
import com.saravanan.erp.masterdata.catalog.product.ProductDtos.VariantResponse;
import com.saravanan.erp.masterdata.catalog.product.ProductService.NewProduct;
import com.saravanan.erp.masterdata.catalog.product.ProductService.ProductChange;
import com.saravanan.erp.masterdata.catalog.product.ProductService.ProductFilter;
import com.saravanan.erp.masterdata.catalog.product.ProductService.ProductView;
import com.saravanan.erp.masterdata.catalog.uom.Uom;
import com.saravanan.erp.masterdata.support.PageResponse;
import com.saravanan.erp.platform.security.CurrentActor;
import com.saravanan.erp.platform.web.EntityTags;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/master-data/v1/products")
public class ProductController {

    private static final String BASE = "/api/master-data/v1/products/";

    private final ProductService products;
    private final VariantService variants;

    public ProductController(ProductService products, VariantService variants) {
        this.products = products;
        this.variants = variants;
    }

    @GetMapping
    public PageResponse<ProductResponse> search(@RequestParam(required = false) UUID categoryId,
                                                @RequestParam(required = false) UUID brandId,
                                                @RequestParam(required = false) ItemType itemType,
                                                @RequestParam(required = false) TrackingMode trackingMode,
                                                @RequestParam(required = false) Boolean active,
                                                @RequestParam(required = false) @Size(max = 50) String q,
                                                @RequestParam(defaultValue = "0") @Min(0) @Max(100_000) int page,
                                                @RequestParam(defaultValue = "50") @Min(1) @Max(200) int size) {
        Map<UUID, Uom> uoms = products.uomsById();
        return PageResponse.of(products.search(new ProductFilter(categoryId, brandId, itemType, trackingMode, active, q), page, size),
                product -> ProductResponse.summary(product, uoms));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ProductResponse> get(@PathVariable UUID id) {
        return ok(products.get(id));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('" + MANAGE_PRODUCT + "')")
    public ResponseEntity<ProductResponse> create(@Valid @RequestBody CreateProductRequest request) {
        NewProduct product = new NewProduct(request.code(), request.name(), request.categoryId(), request.brandId(),
                request.itemType(), request.trackingMode(), request.stockUom(), request.salesUom(), request.purchaseUom(),
                request.saleable(), request.purchasable(), request.manufactured());
        List<VariantService.NewVariant> firstVariants = request.variants() == null ? List.of()
                : request.variants().stream().map(NewVariantRequest::toNewVariant).toList();
        ProductView view = products.create(product, firstVariants, CurrentActor.id());
        return ResponseEntity.created(URI.create(BASE + view.product().getId()))
                .eTag(EntityTags.of(view.product().getVersion()))
                .body(ProductResponse.of(view));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('" + MANAGE_PRODUCT + "')")
    public ResponseEntity<ProductResponse> update(@PathVariable UUID id,
                                                  @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
                                                  @Valid @RequestBody UpdateProductRequest request) {
        ProductChange change = new ProductChange(request.name(), request.categoryId(), request.brandId(), request.salesUom(),
                request.purchaseUom(), request.saleable(), request.purchasable(), request.manufactured(),
                request.itemType(), request.trackingMode(), request.stockUom());
        return ok(products.update(id, ifMatch, change, CurrentActor.id()));
    }

    @PostMapping("/{id}:deactivate")
    @PreAuthorize("hasAuthority('" + MANAGE_PRODUCT + "')")
    public ResponseEntity<ProductResponse> deactivate(@PathVariable UUID id,
                                                      @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch) {
        return ok(products.deactivate(id, ifMatch, CurrentActor.id()));
    }

    @PostMapping("/{id}:activate")
    @PreAuthorize("hasAuthority('" + MANAGE_PRODUCT + "')")
    public ResponseEntity<ProductResponse> activate(@PathVariable UUID id,
                                                    @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch) {
        return ok(products.activate(id, ifMatch, CurrentActor.id()));
    }

    @PostMapping("/{id}/variants")
    @PreAuthorize("hasAuthority('" + MANAGE_PRODUCT + "')")
    public ResponseEntity<VariantResponse> addVariant(@PathVariable UUID id, @Valid @RequestBody NewVariantRequest request) {
        Variant variant = variants.add(id, List.of(request.toNewVariant()), CurrentActor.id()).getFirst();
        return ResponseEntity.created(URI.create("/api/master-data/v1/variants/" + variant.getId()))
                .eTag(EntityTags.of(variant.getVersion()))
                .body(VariantResponse.of(variant, List.of()));
    }

    @PostMapping("/{id}/uom-conversions")
    @PreAuthorize("hasAuthority('" + MANAGE_PRODUCT + "')")
    public ResponseEntity<ConversionResponse> addConversion(@PathVariable UUID id,
                                                            @Valid @RequestBody CreateConversionRequest request) {
        UomConversion conversion = products.addConversion(id, request.fromUom(), request.toUom(), request.factor(),
                request.effectiveFrom(), CurrentActor.id());
        return ResponseEntity.created(URI.create(BASE + id))
                .body(ConversionResponse.of(conversion, products.uomsById()));
    }

    private static ResponseEntity<ProductResponse> ok(ProductView view) {
        return ResponseEntity.ok().eTag(EntityTags.of(view.product().getVersion())).body(ProductResponse.of(view));
    }
}
