package com.store.whatsapp;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

import org.springframework.stereotype.Component;

/** Builds https://wa.me click-to-chat links. Opening a link does not send anything from the server. */
@Component
public class WhatsAppLinks {
    private final String defaultCountryCode;

    WhatsAppLinks(WhatsAppProperties properties) {
        this.defaultCountryCode = properties.defaultCountryCode();
    }

    public Optional<String> chat(String phone, String text) {
        return internationalDigits(phone).map(digits -> text == null || text.isBlank()
                ? "https://wa.me/" + digits
                : "https://wa.me/" + digits + "?text=" + URLEncoder.encode(text, StandardCharsets.UTF_8).replace("+", "%20"));
    }

    /**
     * Normalises a phone number to international digits. Numbers written with "+" or "00" keep their country code;
     * 8-digit local numbers receive the configured default country code. Returns empty when the result is invalid.
     */
    public Optional<String> internationalDigits(String phone) {
        if (phone == null) return Optional.empty();
        var trimmed = phone.strip();
        var digits = trimmed.replaceAll("[^0-9]", "");
        if (!trimmed.startsWith("+")) {
            if (digits.startsWith("00")) digits = digits.substring(2);
            else if (digits.length() == 8) digits = defaultCountryCode + digits;
        }
        return digits.matches("[1-9][0-9]{6,14}") ? Optional.of(digits) : Optional.empty();
    }
}
