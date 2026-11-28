package com.saravanan.erp.masterdata.organisation.location;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import tools.jackson.databind.json.JsonMapper;

/** Maps {@link Address} to the {@code location.address} JSON column. */
@Converter
public class AddressJsonConverter implements AttributeConverter<Address, String> {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Override
    public String convertToDatabaseColumn(Address address) {
        return address == null ? null : JSON.writeValueAsString(address);
    }

    @Override
    public Address convertToEntityAttribute(String json) {
        return json == null ? null : JSON.readValue(json, Address.class);
    }
}
