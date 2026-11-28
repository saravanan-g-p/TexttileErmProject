package com.saravanan.erp.masterdata.catalog.product;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import java.util.Collections;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Maps a variant's flat attribute map to the {@code variant.attributes} JSON column. An empty map is stored as NULL. */
@Converter
public class AttributesJsonConverter implements AttributeConverter<Map<String, String>, String> {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TypeReference<TreeMap<String, String>> TYPE = new TypeReference<>() {
    };

    @Override
    public String convertToDatabaseColumn(Map<String, String> attributes) {
        return attributes == null || attributes.isEmpty() ? null : JSON.writeValueAsString(new TreeMap<>(attributes));
    }

    @Override
    public Map<String, String> convertToEntityAttribute(String json) {
        if (json == null) {
            return Collections.emptySortedMap();
        }
        SortedMap<String, String> map = JSON.readValue(json, TYPE);
        return Collections.unmodifiableSortedMap(map);
    }
}
