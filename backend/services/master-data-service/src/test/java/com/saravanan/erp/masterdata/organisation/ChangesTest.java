package com.saravanan.erp.masterdata.organisation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ChangesTest {

    @Test
    void listsOnlyChangedFieldsWithFromAndTo() {
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("name", "Anna Nagar");
        before.put("stateCode", "33");
        before.put("taxRegistrationId", null);
        Map<String, Object> after = new LinkedHashMap<>(before);
        after.put("name", "Velachery");
        after.put("taxRegistrationId", "r-1");

        Map<String, Object> changes = Changes.between(before, after);
        assertThat(changes).containsOnlyKeys("name", "taxRegistrationId");
        assertThat(changes.get("name")).isEqualTo(Map.of("from", "Anna Nagar", "to", "Velachery"));
        Map<String, Object> registration = new HashMap<>();
        registration.put("from", null);
        registration.put("to", "r-1");
        assertThat(changes.get("taxRegistrationId")).isEqualTo(registration);
    }

    @Test
    void noChangesIsEmpty() {
        assertThat(Changes.between(Map.of("a", 1), Map.of("a", 1))).isEmpty();
    }
}
