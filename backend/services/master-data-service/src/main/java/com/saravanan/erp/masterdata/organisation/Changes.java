package com.saravanan.erp.masterdata.organisation;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Builds the {@code changed_fields} JSON of an audit row from before and after snapshots. */
public final class Changes {

    private Changes() {
    }

    /** Fields whose value differs, as {@code field -> {"from": old, "to": new}}, in snapshot order. */
    public static Map<String, Object> between(Map<String, ?> before, Map<String, ?> after) {
        Map<String, Object> changes = new LinkedHashMap<>();
        for (Map.Entry<String, ?> entry : after.entrySet()) {
            Object from = before.get(entry.getKey());
            if (!Objects.equals(from, entry.getValue())) {
                Map<String, Object> change = new LinkedHashMap<>();
                change.put("from", from);
                change.put("to", entry.getValue());
                changes.put(entry.getKey(), change);
            }
        }
        return changes;
    }
}
