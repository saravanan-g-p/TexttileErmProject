package com.saravanan.erp.masterdata.organisation.location;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LocationRepository extends JpaRepository<Location, UUID>, JpaSpecificationExecutor<Location> {

    @Query("select l.code from Location l where l.code in :codes order by l.code")
    List<String> findExistingCodes(@Param("codes") Collection<String> codes);

    List<Location> findByParentLocationIdOrderByCodeAsc(UUID parentLocationId);

    boolean existsByLegalEntityIdAndActiveTrue(UUID legalEntityId);
}
