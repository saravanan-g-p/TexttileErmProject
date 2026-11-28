package com.saravanan.erp.masterdata.catalog.uom;

import com.saravanan.erp.platform.web.ApiException;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Resolves unit codes from requests to rows, and unit ids to codes for responses and events. The API speaks
 * codes; the tables store ids.
 */
@Component
public class Uoms {

    public static final String NOT_FOUND = "UOM_NOT_FOUND";
    public static final String INACTIVE = "UOM_INACTIVE";

    private final UomRepository uoms;

    public Uoms(UomRepository uoms) {
        this.uoms = uoms;
    }

    /** An active unit for a write. Unknown is 422 UOM_NOT_FOUND; inactive is 422 UOM_INACTIVE. */
    @Transactional(readOnly = true)
    public Uom activeByCode(String code) {
        Uom uom = uoms.findByCode(code).orElseThrow(() -> ApiException.unprocessable(NOT_FOUND, "No unit " + code));
        if (!uom.isActive()) {
            throw ApiException.unprocessable(INACTIVE, "Unit " + code + " is inactive");
        }
        return uom;
    }

    /** Every unit by id. The table holds a handful of seeded rows, so one read per request is cheap. */
    @Transactional(readOnly = true)
    public Map<UUID, Uom> byId() {
        return uoms.findAll().stream().collect(Collectors.toUnmodifiableMap(Uom::getId, Function.identity()));
    }
}
