package com.saravanan.erp.masterdata.catalog.barcode;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface BarcodeRepository extends JpaRepository<Barcode, UUID> {

    Optional<Barcode> findByCode(String code);

    boolean existsByCode(String code);

    long countByVariantIdAndActiveTrue(UUID variantId);

    List<Barcode> findByVariantIdOrderByCodeAsc(UUID variantId);

    /** Active barcodes of many variants in one query, for the events of a product change. */
    List<Barcode> findByVariantIdInAndActiveTrueOrderByCodeAsc(Collection<UUID> variantIds);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from Barcode b where b.code = :code")
    Optional<Barcode> findForStatusChange(@Param("code") String code);
}
