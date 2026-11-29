package com.saravanan.erp.masterdata.access;

import com.saravanan.erp.platform.web.ApiException;

/** At least 8 characters with a letter and a digit, and not the username. */
final class PasswordPolicy {

    static final String WEAK_PASSWORD = "WEAK_PASSWORD";

    private PasswordPolicy() {
    }

    static void check(String password, String username) {
        boolean letter = password.chars().anyMatch(Character::isLetter);
        boolean digit = password.chars().anyMatch(Character::isDigit);
        if (password.length() < 8 || !letter || !digit || password.equalsIgnoreCase(username)) {
            throw ApiException.unprocessable(WEAK_PASSWORD,
                    "The password needs at least 8 characters, with a letter and a digit, and must not be the username");
        }
    }
}
