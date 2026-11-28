package com.saravanan.erp.masterdata.catalog.uom;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UomRepository extends JpaRepository<Uom, UUID> {

    Optional<Uom> findByCode(String code);

    List<Uom> findAllByOrderByCodeAsc();
}
