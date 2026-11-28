package com.saravanan.erp.masterdata.catalog.product;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProductRepository extends JpaRepository<Product, UUID>, JpaSpecificationExecutor<Product> {

    boolean existsByCode(String code);

    boolean existsByCategoryIdAndActiveTrue(UUID categoryId);

    boolean existsByBrandIdAndActiveTrue(UUID brandId);

    /**
     * Exclusive lock for adding variants and for status changes, so the variant limit is counted safely and
     * a variant is never added to a product being deactivated.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Product p where p.id = :id")
    Optional<Product> findForUpdate(@Param("id") UUID id);
}
