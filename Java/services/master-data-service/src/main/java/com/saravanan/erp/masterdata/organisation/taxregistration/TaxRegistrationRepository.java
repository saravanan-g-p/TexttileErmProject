package com.saravanan.erp.masterdata.organisation.taxregistration;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TaxRegistrationRepository extends JpaRepository<TaxRegistration, UUID> {

    boolean existsByGstin(String gstin);

    List<TaxRegistration> findAllByOrderByGstinAsc();

    List<TaxRegistration> findByLegalEntityIdOrderByGstinAsc(UUID legalEntityId);
}
