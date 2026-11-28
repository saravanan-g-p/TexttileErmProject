package com.saravanan.erp.masterdata.catalog.product;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UomConversionRepository extends JpaRepository<UomConversion, UUID> {

    List<UomConversion> findByProductIdOrderByFromUomIdAscToUomIdAscEffectiveFromAsc(UUID productId);

    boolean existsByProductIdAndFromUomIdAndToUomIdAndEffectiveFrom(UUID productId, UUID fromUomId, UUID toUomId,
                                                                    LocalDate effectiveFrom);

    /** True when a conversion from one unit to another is in effect on {@code date}. */
    boolean existsByProductIdAndFromUomIdAndToUomIdAndEffectiveFromLessThanEqual(UUID productId, UUID fromUomId,
                                                                                 UUID toUomId, LocalDate date);
}
