package com.saravanan.erp.masterdata.organisation.taxregistration;

import static com.saravanan.erp.masterdata.organisation.OrganisationRules.GSTIN_PATTERN;
import static com.saravanan.erp.masterdata.organisation.OrganisationRules.REGISTRATION_TYPE_PATTERN;
import static com.saravanan.erp.masterdata.organisation.OrganisationRules.STATE_CODE_PATTERN;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Request and response bodies for {@code /tax-registrations}. [UNRESOLVED-GST] */
public final class TaxRegistrationDtos {

    private TaxRegistrationDtos() {
    }

    public record CreateTaxRegistrationRequest(
            @NotNull UUID legalEntityId,
            @NotNull @Pattern(regexp = GSTIN_PATTERN, message = "must be 15 upper-case letters or digits") String gstin,
            @NotNull @Pattern(regexp = STATE_CODE_PATTERN, message = "must be a two-digit state code") String stateCode,
            @Pattern(regexp = REGISTRATION_TYPE_PATTERN, message = "must be an upper-case token of at most 30 characters") String registrationType,
            @NotNull LocalDate effectiveFrom,
            LocalDate effectiveTo) {

        @AssertTrue(message = "must not be before effectiveFrom")
        public boolean isEffectiveToValid() {
            return effectiveTo == null || effectiveFrom == null || !effectiveTo.isBefore(effectiveFrom);
        }
    }

    public record UpdateTaxRegistrationRequest(
            @Pattern(regexp = REGISTRATION_TYPE_PATTERN, message = "must be an upper-case token of at most 30 characters") String registrationType,
            LocalDate effectiveTo) {
    }

    public record TaxRegistrationResponse(
            UUID id,
            UUID legalEntityId,
            String gstin,
            String stateCode,
            String registrationType,
            LocalDate effectiveFrom,
            LocalDate effectiveTo,
            Instant createdAt,
            Instant updatedAt,
            int version) {

        static TaxRegistrationResponse of(TaxRegistration registration) {
            return new TaxRegistrationResponse(registration.getId(), registration.getLegalEntityId(), registration.getGstin(),
                    registration.getStateCode(), registration.getRegistrationType(), registration.getEffectiveFrom(),
                    registration.getEffectiveTo(), registration.getCreatedAt(), registration.getUpdatedAt(),
                    registration.getVersion());
        }
    }
}
