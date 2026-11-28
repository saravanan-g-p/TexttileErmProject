package com.saravanan.erp.masterdata.organisation.legalentity;

import static com.saravanan.erp.masterdata.organisation.OrganisationRules.CODE_PATTERN;
import static com.saravanan.erp.masterdata.organisation.OrganisationRules.LEGAL_NAME_MAX;
import static com.saravanan.erp.masterdata.organisation.OrganisationRules.PAN_PATTERN;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

/** Request and response bodies for {@code /legal-entities}. */
public final class LegalEntityDtos {

    private LegalEntityDtos() {
    }

    public record CreateLegalEntityRequest(
            @NotNull @Pattern(regexp = CODE_PATTERN, message = "must be 1 to 20 upper-case letters, digits or hyphens") String code,
            @NotBlank @Size(max = LEGAL_NAME_MAX) String legalName,
            @NotNull @Pattern(regexp = PAN_PATTERN, message = "must be a PAN: 5 upper-case letters, 4 digits, 1 upper-case letter") String pan,
            @NotNull @Min(1) @Max(12) Integer fyStartMonth) {
    }

    public record UpdateLegalEntityRequest(@NotBlank @Size(max = LEGAL_NAME_MAX) String legalName) {
    }

    public record LegalEntityResponse(
            UUID id,
            String code,
            String legalName,
            String pan,
            String baseCurrency,
            int fyStartMonth,
            boolean active,
            Instant createdAt,
            Instant updatedAt,
            int version) {

        static LegalEntityResponse of(LegalEntity entity) {
            return new LegalEntityResponse(entity.getId(), entity.getCode(), entity.getLegalName(), entity.getPan(),
                    entity.getBaseCurrency(), entity.getFyStartMonth(), entity.isActive(), entity.getCreatedAt(),
                    entity.getUpdatedAt(), entity.getVersion());
        }
    }
}
