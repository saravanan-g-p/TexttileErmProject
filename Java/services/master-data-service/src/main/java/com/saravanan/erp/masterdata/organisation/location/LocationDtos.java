package com.saravanan.erp.masterdata.organisation.location;

import static com.saravanan.erp.masterdata.organisation.OrganisationRules.CODE_PATTERN;
import static com.saravanan.erp.masterdata.organisation.OrganisationRules.LOCATION_NAME_MAX;
import static com.saravanan.erp.masterdata.organisation.OrganisationRules.STATE_CODE_PATTERN;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;

/** Request and response bodies for {@code /locations}. */
public final class LocationDtos {

    private LocationDtos() {
    }

    /** Creates a site. Sub-locations are never created directly. */
    public record CreateLocationRequest(
            @NotNull @Pattern(regexp = CODE_PATTERN, message = "must be 1 to 20 upper-case letters, digits or hyphens") String code,
            @NotBlank @Size(max = LOCATION_NAME_MAX) String name,
            @NotNull LocationType locationType,
            @NotNull UUID legalEntityId,
            UUID taxRegistrationId,
            @NotNull @Pattern(regexp = STATE_CODE_PATTERN, message = "must be a two-digit state code") String stateCode,
            @NotNull @Valid Address address,
            @NotNull Boolean stockHolding) {
    }

    /** Replaces a site's editable fields. Code, type and legal entity never change. */
    public record UpdateLocationRequest(
            @NotBlank @Size(max = LOCATION_NAME_MAX) String name,
            UUID taxRegistrationId,
            @NotNull @Pattern(regexp = STATE_CODE_PATTERN, message = "must be a two-digit state code") String stateCode,
            @NotNull @Valid Address address,
            @NotNull Boolean stockHolding) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record LocationResponse(
            UUID id,
            String code,
            String name,
            LocationType locationType,
            UUID parentLocationId,
            UUID legalEntityId,
            UUID taxRegistrationId,
            String stateCode,
            Address address,
            boolean stockHolding,
            boolean active,
            Instant createdAt,
            Instant updatedAt,
            int version,
            List<LocationResponse> subLocations) {

        static LocationResponse of(Location location) {
            return of(location, null);
        }

        static LocationResponse of(Location location, List<Location> subLocations) {
            return new LocationResponse(location.getId(), location.getCode(), location.getName(),
                    location.getLocationType(), location.getParentLocationId(), location.getLegalEntityId(),
                    location.getTaxRegistrationId(), location.getStateCode(), location.getAddress(),
                    location.isStockHolding(), location.isActive(), location.getCreatedAt(), location.getUpdatedAt(),
                    location.getVersion(),
                    subLocations == null ? null : subLocations.stream().map(LocationResponse::of).toList());
        }
    }

    public record LocationPage(List<LocationResponse> items, int page, int size, long totalItems, int totalPages) {

        static LocationPage of(Page<Location> page) {
            return new LocationPage(page.getContent().stream().map(LocationResponse::of).toList(),
                    page.getNumber(), page.getSize(), page.getTotalElements(), page.getTotalPages());
        }
    }
}
