package com.saravanan.erp.masterdata.catalog.uom;

import com.saravanan.erp.platform.persistence.AuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

/**
 * A unit of measure. Seeded by V3 and read-only (decision D5): changing the decimals of a unit that stock is
 * held in would reinterpret every ledger quantity.
 */
@Entity
@Immutable
@Table(name = "uom")
public class Uom extends AuditedEntity {

    @Column(name = "code", nullable = false, updatable = false, length = 10)
    private String code;

    @Column(name = "name", nullable = false, updatable = false, length = 40)
    private String name;

    @Column(name = "decimals_allowed", nullable = false, updatable = false, columnDefinition = "tinyint")
    private int decimalsAllowed;

    @Column(name = "is_active", nullable = false, updatable = false)
    private boolean active;

    protected Uom() {
        // for JPA
    }

    public String getCode() {
        return code;
    }

    public String getName() {
        return name;
    }

    public int getDecimalsAllowed() {
        return decimalsAllowed;
    }

    public boolean isActive() {
        return active;
    }
}
