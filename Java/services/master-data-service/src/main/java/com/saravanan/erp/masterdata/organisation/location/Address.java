package com.saravanan.erp.masterdata.organisation.location;

import static com.saravanan.erp.masterdata.organisation.OrganisationRules.ADDRESS_LINE_MAX;
import static com.saravanan.erp.masterdata.organisation.OrganisationRules.CITY_MAX;
import static com.saravanan.erp.masterdata.organisation.OrganisationRules.PINCODE_PATTERN;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * A site's postal address, stored in {@code location.address} as JSON. The state is the location's
 * {@code stateCode}, so it is not repeated here.
 */
public record Address(
        @NotBlank @Size(max = ADDRESS_LINE_MAX) String line1,
        @Size(max = ADDRESS_LINE_MAX) String line2,
        @NotBlank @Size(max = CITY_MAX) String city,
        @NotNull @Pattern(regexp = PINCODE_PATTERN, message = "must be a 6-digit PIN code") String pincode) {

    /** Trims text and drops an empty second line, so equal addresses compare equal. */
    public Address normalised() {
        String second = line2 == null || line2.isBlank() ? null : line2.strip();
        return new Address(line1.strip(), second, city.strip(), pincode);
    }
}
