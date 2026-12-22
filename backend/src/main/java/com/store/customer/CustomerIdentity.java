package com.store.customer;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Optional;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class CustomerIdentity {
    public static final String COOKIE = "EUROLINE_CUSTOMER";
    private final JdbcTemplate jdbc;

    public CustomerIdentity(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<UUID> optional(String token) {
        if (token == null) return Optional.empty();
        if (!token.matches("[A-Za-z0-9_-]{43}")) throw expired();
        return Optional.of(jdbc.query("""
                select a.id from customer_sessions s join customer_accounts a on a.id = s.customer_id
                where s.token_hash = ? and s.expires_at > now() and a.enabled
                  and (a.email_verified or a.phone_verified) and a.security_version = s.security_version
                """, (rs, row) -> rs.getObject(1, UUID.class), hash(token))
                .stream().findFirst().orElseThrow(CustomerIdentity::expired));
    }

    public UUID require(String token) {
        return optional(token).orElseThrow(CustomerIdentity::expired);
    }

    /** Public reviewer name: first name plus last initial (e.g. "Ravi K."), never the full name or contact details. */
    public String publicName(UUID customerId) {
        var name = jdbc.queryForObject("select display_name from customer_accounts where id = ?", String.class, customerId);
        var parts = name == null ? new String[0] : name.trim().split("\\s+");
        if (parts.length == 0 || parts[0].isEmpty()) return "Customer";
        var first = parts[0].length() > 40 ? parts[0].substring(0, 40) : parts[0];
        return parts.length > 1 ? first + " " + parts[parts.length - 1].substring(0, 1).toUpperCase() + "." : first;
    }

    static byte[] hash(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static ResponseStatusException expired() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Customer sign-in required");
    }
}
