package com.saravanan.erp.masterdata.catalog.barcode;

/**
 * EAN-13 numbers for system-issued variant barcodes (decision D6): the two-digit prefix 21 from the
 * store-internal range, a ten-digit counter and the GS1 check digit. 22 is reserved for the roll, piece
 * and lot labels inventory-sales will issue. The format lives only here, so a change of prefix or symbology
 * touches this class and its tests.
 */
public final class Ean13 {

    public static final String VARIANT_PREFIX = "21";
    public static final String STOCK_UNIT_PREFIX = "22";
    public static final long MAX_COUNTER = 9_999_999_999L;

    private Ean13() {
    }

    /** The thirteen-digit code for one counter value. */
    public static String issue(String prefix, long counter) {
        if (prefix.length() != 2 || !prefix.chars().allMatch(Character::isDigit)) {
            throw new IllegalArgumentException("Prefix must be two digits");
        }
        if (counter < 1 || counter > MAX_COUNTER) {
            throw new IllegalArgumentException("Counter out of range: " + counter);
        }
        String body = prefix + String.format("%010d", counter);
        return body + checkDigit(body);
    }

    /** True when a code is thirteen digits starting with a prefix this system issues or reserves. */
    public static boolean inReservedRange(String code) {
        return code.length() == 13 && code.chars().allMatch(c -> c >= '0' && c <= '9')
                && (code.startsWith(VARIANT_PREFIX) || code.startsWith(STOCK_UNIT_PREFIX));
    }

    /**
     * True for a GTIN-12 (UPC-A), GTIN-13 (EAN-13) or GTIN-14 whose last digit is the right check digit.
     * Codes of other lengths, or with non-digits, are not GTINs and return false.
     */
    public static boolean isValidGtin(String code) {
        if (!looksLikeGtin(code)) {
            return false;
        }
        String body = code.substring(0, code.length() - 1);
        return checkDigit(body) == code.charAt(code.length() - 1) - '0';
    }

    /** All digits, and 12, 13 or 14 long: the lengths whose check digit vendor registration verifies. */
    public static boolean looksLikeGtin(String code) {
        int length = code.length();
        return (length == 12 || length == 13 || length == 14) && code.chars().allMatch(c -> c >= '0' && c <= '9');
    }

    /** GS1 mod-10: weights 3 and 1 alternate from the rightmost body digit. */
    static int checkDigit(String body) {
        int sum = 0;
        for (int i = 0; i < body.length(); i++) {
            int digit = body.charAt(body.length() - 1 - i) - '0';
            if (digit < 0 || digit > 9) {
                throw new IllegalArgumentException("Not a digit string: " + body);
            }
            sum += i % 2 == 0 ? digit * 3 : digit;
        }
        return (10 - sum % 10) % 10;
    }
}
