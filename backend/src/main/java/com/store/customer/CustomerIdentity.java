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
