package com.saravanan.erp.masterdata.organisation.legalentity;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LegalEntityRepository extends JpaRepository<LegalEntity, UUID> {

    boolean existsByCode(String code);

    boolean existsByPan(String pan);

    List<LegalEntity> findAllByOrderByCodeAsc();

    List<LegalEntity> findByActiveOrderByCodeAsc(boolean active);

    /**
     * Shared lock for creating a child row: a concurrent deactivation waits for this transaction, and this
     * transaction waits for a deactivation in progress, so no active child is ever left under an inactive
     * entity.
     */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select e from LegalEntity e where e.id = :id")
    Optional<LegalEntity> findForChildCreation(@Param("id") UUID id);

    /** Exclusive lock for activation changes. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from LegalEntity e where e.id = :id")
    Optional<LegalEntity> findForStatusChange(@Param("id") UUID id);
}
