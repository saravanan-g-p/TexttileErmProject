package com.saravanan.erp.masterdata.catalog.product;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface VariantRepository extends JpaRepository<Variant, UUID>, JpaSpecificationExecutor<Variant> {

    List<Variant> findByProductIdOrderBySkuCodeAsc(UUID productId);

    long countByProductId(UUID productId);

    boolean existsBySkuCode(String skuCode);

    boolean existsByProductIdAndSizeCodeAndColourCode(UUID productId, String sizeCode, String colourCode);

    /**
     * Locks the variant and increments its version at once. Used for barcode changes, which change the
     * variant's event (its active barcodes) without changing a variant column, so consumers can still order
     * the variant part of the event by version.
     */
    @Lock(LockModeType.PESSIMISTIC_FORCE_INCREMENT)
    @Query("select v from Variant v where v.id = :id")
    Optional<Variant> findForBarcodeChange(@Param("id") UUID id);
}
