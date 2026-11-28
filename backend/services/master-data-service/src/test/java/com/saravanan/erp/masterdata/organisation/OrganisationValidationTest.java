package com.saravanan.erp.masterdata.organisation;

import static org.assertj.core.api.Assertions.assertThat;

import com.saravanan.erp.masterdata.organisation.legalentity.LegalEntityDtos.CreateLegalEntityRequest;
import com.saravanan.erp.masterdata.organisation.location.Address;
import com.saravanan.erp.masterdata.organisation.location.LocationDtos.CreateLocationRequest;
import com.saravanan.erp.masterdata.organisation.location.LocationType;
import com.saravanan.erp.masterdata.organisation.taxregistration.TaxRegistrationDtos.CreateTaxRegistrationRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.time.LocalDate;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class OrganisationValidationTest {

    private static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();
    private static final Validator VALIDATOR = FACTORY.getValidator();
    private static final Address ADDRESS = new Address("12 Usman Road", null, "Chennai", "600017");

    @AfterAll
    static void close() {
        FACTORY.close();
    }

    @ParameterizedTest
    @ValueSource(strings = {"HO", "BR-01", "CW", "A", "12345678901234567890"})
    void acceptsCodes(String code) {
        assertThat(invalidFields(legalEntity(code, "ABCDE1234F"))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "br-01", "-BR", "BR 01", "BR_01", "123456789012345678901", "BR/01"})
    void rejectsCodes(String code) {
        assertThat(invalidFields(legalEntity(code, "ABCDE1234F"))).containsExactly("code");
    }

    @ParameterizedTest
    @ValueSource(strings = {"abcde1234f", "ABCD1234FF", "ABCDE12345", "ABCDE1234", "ABCDE1234FG"})
    void rejectsPans(String pan) {
        assertThat(invalidFields(legalEntity("HO", pan))).containsExactly("pan");
    }

    @Test
    void financialYearStartIsAMonth() {
        assertThat(invalidFields(new CreateLegalEntityRequest("HO", "Name", "ABCDE1234F", 0))).containsExactly("fyStartMonth");
        assertThat(invalidFields(new CreateLegalEntityRequest("HO", "Name", "ABCDE1234F", 12))).isEmpty();
    }

    @Test
    void gstinIsCheckedForLengthAndCharactersOnly() {
        // [UNRESOLVED-GST] No structure or checksum rule: any 15 upper-case letters or digits pass.
        assertThat(invalidFields(registration("ZZZZZZZZZZZZZZZ", "33"))).isEmpty();
        assertThat(invalidFields(registration("33ABCDE1234F1Z", "33"))).containsExactly("gstin");
        assertThat(invalidFields(registration("33abcde1234f1z5", "33"))).containsExactly("gstin");
    }

    @Test
    void stateCodeIsTwoDigits() {
        assertThat(invalidFields(registration("33ABCDE1234F1Z5", "TN"))).containsExactly("stateCode");
        assertThat(invalidFields(registration("33ABCDE1234F1Z5", "3"))).containsExactly("stateCode");
    }

    @Test
    void registrationPeriodMustNotEndBeforeItStarts() {
        CreateTaxRegistrationRequest request = new CreateTaxRegistrationRequest(UUID.randomUUID(), "33ABCDE1234F1Z5", "33",
                null, LocalDate.of(2026, 4, 1), LocalDate.of(2026, 3, 31));
        assertThat(invalidFields(request)).containsExactly("effectiveToValid");
    }

    @Test
    void siteAddressIsValidatedInside() {
        Address bad = new Address(" ", null, "Chennai", "060017");
        CreateLocationRequest request = new CreateLocationRequest("BR-01", "Anna Nagar", LocationType.BRANCH,
                UUID.randomUUID(), null, "33", bad, true);
        assertThat(invalidFields(request)).containsExactly("address.line1", "address.pincode");
    }

    private static CreateLegalEntityRequest legalEntity(String code, String pan) {
        return new CreateLegalEntityRequest(code, "Saravanan Textiles", pan, 4);
    }

    private static CreateTaxRegistrationRequest registration(String gstin, String stateCode) {
        return new CreateTaxRegistrationRequest(UUID.randomUUID(), gstin, stateCode, null, LocalDate.of(2026, 4, 1), null);
    }

    private static Set<String> invalidFields(Object request) {
        Set<String> fields = new TreeSet<>();
        for (ConstraintViolation<Object> violation : VALIDATOR.validate(request)) {
            fields.add(violation.getPropertyPath().toString());
        }
        return fields;
    }
}
