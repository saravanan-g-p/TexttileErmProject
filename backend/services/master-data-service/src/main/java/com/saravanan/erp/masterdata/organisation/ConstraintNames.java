package com.saravanan.erp.masterdata.organisation;

import java.util.Locale;
import java.util.Optional;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;

/** Finds which database constraint a failed write broke, so the service can name the problem. */
public final class ConstraintNames {

    private ConstraintNames() {
    }

    public static Optional<String> of(DataIntegrityViolationException exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException violation && violation.getConstraintName() != null) {
                return Optional.of(normalise(violation.getConstraintName()));
            }
        }
        return Optional.empty();
    }

    /** MySQL reports a duplicate key as {@code table.uk_name}; keep only the constraint name. */
    private static String normalise(String name) {
        int dot = name.lastIndexOf('.');
        return (dot >= 0 ? name.substring(dot + 1) : name).toLowerCase(Locale.ROOT);
    }
}
