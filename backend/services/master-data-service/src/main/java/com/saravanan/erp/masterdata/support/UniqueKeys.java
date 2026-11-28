package com.saravanan.erp.masterdata.support;

import com.saravanan.erp.platform.web.ApiException;
import java.util.Map;
import java.util.function.Supplier;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * Turns a unique-key violation caught at flush into the same problem the pre-check returns, so a request
 * that loses a race with a concurrent create gets 409 with its code, not a generic conflict.
 */
public final class UniqueKeys {

    private UniqueKeys() {
    }

    /** Runs the write; a violation of one of {@code problems}' keys becomes that problem, anything else is rethrown. */
    public static void translate(Runnable write, Map<String, Supplier<ApiException>> problems) {
        try {
            write.run();
        } catch (DataIntegrityViolationException e) {
            Supplier<ApiException> problem = ConstraintNames.of(e).map(problems::get).orElse(null);
            if (problem == null) {
                throw e;
            }
            throw problem.get();
        }
    }
}
