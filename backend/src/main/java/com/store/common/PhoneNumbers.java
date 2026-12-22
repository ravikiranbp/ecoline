package com.store.common;

import java.util.Optional;

/**
 * Normalises phone numbers typed by customers into E.164 ("+96599991234"). Accepts Arabic-Indic and Eastern
 * Arabic digits, spaces, dashes, dots, slashes and brackets, and the prefixes "+", "00" and "965". Eight-digit
 * numbers are local Kuwait numbers.
 */
public final class PhoneNumbers {
    public static final String INVALID_MESSAGE =
            "Enter a valid phone number, for example +965 9999 1234 (include the country code for numbers outside Kuwait).";
    private static final String KUWAIT = "965";

    private PhoneNumbers() {}

    public static Optional<String> normalize(String raw) {
        if (raw == null) return Optional.empty();
        var digits = asciiDigits(raw).replaceAll("[\\s\\u00A0\\u200E\\u200F().\\-/]", "");
        var international = digits.startsWith("+");
        if (international) digits = digits.substring(1);
        if (!digits.matches("[0-9]+")) return Optional.empty();
        if (!international) {
            if (digits.startsWith("00")) digits = digits.substring(2);
            else if (digits.length() == 8) digits = KUWAIT + digits;
        }
        if (digits.startsWith(KUWAIT) && digits.length() != KUWAIT.length() + 8) return Optional.empty();
        return digits.matches("[1-9][0-9]{7,14}") ? Optional.of("+" + digits) : Optional.empty();
    }

    /** Replaces Arabic-Indic (٠-٩) and Eastern Arabic (۰-۹) digits with ASCII digits. */
    public static String asciiDigits(String value) {
        var result = new StringBuilder(value.length());
        for (var ch : value.toCharArray()) {
            if (ch >= '\u0660' && ch <= '\u0669') result.append((char) ('0' + ch - '\u0660'));
            else if (ch >= '\u06F0' && ch <= '\u06F9') result.append((char) ('0' + ch - '\u06F0'));
            else result.append(ch);
        }
        return result.toString();
    }
}
