package com.saravanan.erp.masterdata.catalog.uom;

import com.saravanan.erp.platform.web.ApiException;
import com.saravanan.erp.platform.web.EntityTags;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Read-only units of measure (decision D5). */
@RestController
@RequestMapping("/api/master-data/v1/uoms")
public class UomController {

    private final UomRepository uoms;

    public UomController(UomRepository uoms) {
        this.uoms = uoms;
    }

    public record UomResponse(UUID id, String code, String name, int decimalsAllowed, boolean active,
                              Instant createdAt, Instant updatedAt, int version) {

        static UomResponse of(Uom uom) {
            return new UomResponse(uom.getId(), uom.getCode(), uom.getName(), uom.getDecimalsAllowed(), uom.isActive(),
                    uom.getCreatedAt(), uom.getUpdatedAt(), uom.getVersion());
        }
    }

    public record UomList(List<UomResponse> items) {
    }

    @GetMapping
    @Transactional(readOnly = true)
    public UomList list() {
        return new UomList(uoms.findAllByOrderByCodeAsc().stream().map(UomResponse::of).toList());
    }

    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    public ResponseEntity<UomResponse> get(@PathVariable UUID id) {
        Uom uom = uoms.findById(id).orElseThrow(() -> ApiException.notFound("UOM_NOT_FOUND", "No unit " + id));
        return ResponseEntity.ok().eTag(EntityTags.of(uom.getVersion())).body(UomResponse.of(uom));
    }
}
