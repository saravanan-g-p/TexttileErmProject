package com.saravanan.erp.masterdata.catalog.barcode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class Ean13Test {

    @Test
    void computesTheGs1CheckDigitOfKnownCodes() {
        // Published examples: EAN-13 4006381333931 and 5901234123457, UPC-A 036000291452, GTIN-14 10012345678902.
        assertThat(Ean13.checkDigit("400638133393")).isEqualTo(1);
        assertThat(Ean13.checkDigit("590123412345")).isEqualTo(7);
        assertThat(Ean13.checkDigit("03600029145")).isEqualTo(2);
        assertThat(Ean13.checkDigit("1001234567890")).isEqualTo(2);
    }

    @Test
    void issuesThirteenDigitCodesWithPrefix21AndAValidCheckDigit() {
        String first = Ean13.issue(Ean13.VARIANT_PREFIX, 1);
        assertThat(first).isEqualTo("2100000000012");
        assertThat(Ean13.isValidGtin(first)).isTrue();

        String last = Ean13.issue(Ean13.VARIANT_PREFIX, Ean13.MAX_COUNTER);
        assertThat(last).hasSize(13).startsWith("219999999999");
        assertThat(Ean13.isValidGtin(last)).isTrue();

        for (long counter = 1; counter < 2_000; counter += 37) {
            String code = Ean13.issue("21", counter);
            assertThat(code).matches("21[0-9]{11}");
            assertThat(Ean13.isValidGtin(code)).as(code).isTrue();
        }
    }

    @Test
    void refusesCountersAndPrefixesOutsideTheFormat() {
        assertThatThrownBy(() -> Ean13.issue("21", 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Ean13.issue("21", Ean13.MAX_COUNTER + 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Ean13.issue("2", 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Ean13.issue("2A", 1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void validatesGtinCheckDigitsOnlyForGtinLengths() {
        assertThat(Ean13.isValidGtin("4006381333931")).isTrue();
        assertThat(Ean13.isValidGtin("4006381333932")).isFalse();
        assertThat(Ean13.isValidGtin("036000291452")).isTrue();
        assertThat(Ean13.isValidGtin("10012345678902")).isTrue();

        assertThat(Ean13.looksLikeGtin("12345678")).isFalse();
        assertThat(Ean13.looksLikeGtin("ABC123456789")).isFalse();
        assertThat(Ean13.looksLikeGtin("400638133393")).isTrue();
    }

    @Test
    void reservesThirteenDigitCodesStarting21Or22() {
        assertThat(Ean13.inReservedRange("2100000000012")).isTrue();
        assertThat(Ean13.inReservedRange("2200000000015")).isTrue();
        assertThat(Ean13.inReservedRange("2300000000014")).isFalse();
        assertThat(Ean13.inReservedRange("210000000001")).isFalse();
        assertThat(Ean13.inReservedRange("21-ABC")).isFalse();
    }
}
