package com.saravanan.erp.masterdata.catalog.category;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CategoryRepository extends JpaRepository<Category, UUID>, JpaSpecificationExecutor<Category> {

    boolean existsByCode(String code);

    boolean existsByParentIdAndActiveTrue(UUID parentId);

    @Query("select c.id from Category c where c.parentId in :parentIds")
    List<UUID> findChildIds(@Param("parentIds") Collection<UUID> parentIds);

    /**
     * Shared lock for adding something under a category (a product or a child category): a deactivation
     * waits for this transaction, and this transaction waits for a deactivation in progress.
     */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select c from Category c where c.id = :id")
    Optional<Category> findForChildCreation(@Param("id") UUID id);

    /** Exclusive lock for activation changes and moves. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Category c where c.id = :id")
    Optional<Category> findForStatusChange(@Param("id") UUID id);
}
