package com.store.common;

import java.util.Optional;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PhoneNumbersTests {
    @Test
    void acceptsCommonKuwaitFormatsAndArabicDigits() {
        for (var typed : new String[] { "99991234", "9999 1234", "9999-1234", "+965 9999 1234", "00965 99991234",
                "96599991234", "(+965) 9999.1234", "٩٩٩٩١٢٣٤", "+٩٦٥ ٩٩٩٩ ١٢٣٤", "۹۹۹۹۱۲۳۴", " 9999 1234 " }) {
            assertEquals(Optional.of("+96599991234"), PhoneNumbers.normalize(typed), typed);
        }
        assertEquals(Optional.of("+919876543210"), PhoneNumbers.normalize("+91 98765 43210"));
        assertEquals(Optional.of("+447700900123"), PhoneNumbers.normalize("0044 7700 900123"));
    }

    @Test
    void rejectsIncompleteOrMalformedNumbers() {
        for (var typed : new String[] { "", "1234", "+965 9999 123", "+965 9999 12345", "phone 99991234", "+", "0599991234" }) {
            assertEquals(Optional.empty(), PhoneNumbers.normalize(typed), typed);
        }
    }
}
