package com.saravanan.erp.masterdata.organisation;

/**
 * Field formats for the organisation module, in one place so request validation, the domain and the tests
 * agree. Anything that is a GST or tax rule is deliberately absent ([UNRESOLVED-GST]).
 */
public final class OrganisationRules {

    /** Business codes: upper-case letters, digits and hyphen, starting with a letter or digit. */
    public static final String CODE_PATTERN = "[A-Z0-9][A-Z0-9-]{0,19}";
    public static final int CODE_MAX = 20;

    /** Indian PAN: five letters, four digits, one letter. An identity format, not a tax rule. */
    public static final String PAN_PATTERN = "[A-Z]{5}[0-9]{4}[A-Z]";

    /**
     * [UNRESOLVED-GST] Length and character set only. The structure, state prefix and checksum checks wait
     * for the CA to confirm the validation rules (Phase 3, Section 3.1).
     */
    public static final String GSTIN_PATTERN = "[A-Z0-9]{15}";

    /** Two-digit GST state code, for example 33 (Tamil Nadu). The list of valid codes arrives with V9. */
    public static final String STATE_CODE_PATTERN = "[0-9]{2}";

    /** [UNRESOLVED-GST] Any upper-case token; the allowed registration types are a GST question. */
    public static final String REGISTRATION_TYPE_PATTERN = "[A-Z][A-Z_]{0,29}";

    /** Six-digit Indian PIN code, which never starts with 0. */
    public static final String PINCODE_PATTERN = "[1-9][0-9]{5}";

    public static final int LEGAL_NAME_MAX = 200;
    public static final int LOCATION_NAME_MAX = 120;
    public static final int ADDRESS_LINE_MAX = 200;
    public static final int CITY_MAX = 100;

    private OrganisationRules() {
    }
}
