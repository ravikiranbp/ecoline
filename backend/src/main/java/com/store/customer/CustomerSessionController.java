package com.store.customer;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class CustomerSessionController {
    private static final Logger log = LoggerFactory.getLogger(CustomerSessionController.class);
    private final CustomerSessions sessions;
    private final CustomerLoginLimits limits;
    private final CustomerIdentity identity;
    private final boolean secureCookie;

    CustomerSessionController(CustomerSessions sessions, CustomerLoginLimits limits, CustomerIdentity identity,
            @Value("${server.servlet.session.cookie.secure:true}") boolean secureCookie) {
        this.sessions = sessions;
        this.limits = limits;
        this.identity = identity;
        this.secureCookie = secureCookie;
    }

    @PostMapping("/api/customer/session")
    ResponseEntity<Void> login(@Valid @RequestBody Login request, HttpServletRequest servlet,
                               HttpServletResponse response,
                               @CookieValue(name = CustomerIdentity.COOKIE, required = false) String oldToken) {
        var identifier = CustomerSessions.normalize(request.identifier());
        var retry = limits.record(servlet.getRemoteAddr(), identifier);
        if (retry > 0) {
            response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(retry));
            log.warn("event=customer_login_rate_limited");
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many sign-in attempts. Try later.");
        }
        var token = sessions.login(identifier, request.password(), oldToken);
        var cookie = ResponseCookie.from(CustomerIdentity.COOKIE, token).httpOnly(true).secure(secureCookie)
                .sameSite("Strict").path("/api").build();
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie.toString())
                .cacheControl(CacheControl.noStore()).build();
    }

    @DeleteMapping("/api/customer/session")
    ResponseEntity<Void> logout(@CookieValue(name = CustomerIdentity.COOKIE, required = false) String token) {
        sessions.logout(token);
        var cookie = ResponseCookie.from(CustomerIdentity.COOKIE, "").httpOnly(true).secure(secureCookie)
                .sameSite("Strict").path("/api").maxAge(0).build();
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie.toString())
                .cacheControl(CacheControl.noStore()).build();
    }

    @GetMapping("/api/customer/me")
    ResponseEntity<CustomerSessions.Profile> me(
            @CookieValue(name = CustomerIdentity.COOKIE, required = false) String token) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(sessions.profile(identity.require(token)));
    }

    @PutMapping("/api/customer/password")
    ResponseEntity<Void> changePassword(@CookieValue(name = CustomerIdentity.COOKIE, required = false) String token,
                                         @Valid @RequestBody PasswordChange request,
                                         HttpServletRequest servlet, HttpServletResponse response) {
        var id = identity.require(token);
        var retry = limits.record(servlet.getRemoteAddr(), "password-change:" + id);
        if (retry > 0) {
            response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(retry));
            log.warn("event=customer_password_change_rate_limited");
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many attempts. Try later.");
        }
        sessions.changePassword(id, token, request.currentPassword(), request.newPassword());
        var cookie = ResponseCookie.from(CustomerIdentity.COOKIE, "").httpOnly(true).secure(secureCookie)
                .sameSite("Strict").path("/api").maxAge(0).build();
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie.toString())
                .cacheControl(CacheControl.noStore()).build();
    }

    record Login(@NotBlank @Size(max = 254) String identifier, @NotBlank @Size(max = 72) String password) {}
    record PasswordChange(@NotBlank @Size(max = 72) String currentPassword,
                          @NotBlank @Size(min = 12, max = 72) String newPassword) {}
}

@Component
class CustomerSessions {
    record Profile(UUID id, String displayName, String email, String phone) {}
    private record Account(UUID id, String passwordHash, long securityVersion, boolean loginAllowed) {}
    private final SecureRandom random = new SecureRandom();
    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwords;
    private final String dummyHash;

    CustomerSessions(JdbcTemplate jdbc, PasswordEncoder passwords) {
        this.jdbc = jdbc;
        this.passwords = passwords;
        this.dummyHash = passwords.encode("unavailable-customer-password");
    }

    @Transactional
    String login(String identifier, String password, String oldToken) {
        var accounts = jdbc.query("""
                select id, password_hash, security_version,
                    enabled and ((email_verified and lower(email) = ?) or (phone_verified and phone = ?))
                from customer_accounts where lower(email) = ? or phone = ?
                """, (rs, row) -> new Account(rs.getObject(1, UUID.class), rs.getString(2),
                rs.getLong(3), rs.getBoolean(4)), identifier, identifier, identifier, identifier);
        var account = accounts.isEmpty() ? null : accounts.getFirst();
        var passwordHash = account == null ? dummyHash : account.passwordHash();
        var validLength = password.getBytes(StandardCharsets.UTF_8).length <= 72;
        var matches = passwords.matches(validLength ? password : "", passwordHash);
        if (!validLength || !matches || account == null || !account.loginAllowed()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid customer credentials");
        }
        if (oldToken != null && oldToken.matches("[A-Za-z0-9_-]{43}")) {
            jdbc.update("delete from customer_sessions where token_hash = ?", CustomerIdentity.hash(oldToken));
        }
        var bytes = new byte[32];
        random.nextBytes(bytes);
        var token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        jdbc.update("""
                insert into customer_sessions (token_hash, customer_id, security_version, expires_at)
                values (?, ?, ?, now() + interval '12 hours')
                """, CustomerIdentity.hash(token), account.id(), account.securityVersion());
        return token;
    }

    @Transactional
    void logout(String token) {
        if (token != null && token.matches("[A-Za-z0-9_-]{43}")) {
            jdbc.update("delete from customer_sessions where token_hash = ?", CustomerIdentity.hash(token));
        }
    }

    Profile profile(UUID id) {
        return jdbc.queryForObject("""
                select id, display_name, case when email_verified then email end,
                    case when phone_verified then phone end from customer_accounts where id = ?
                """, (rs, row) -> new Profile(rs.getObject(1, UUID.class), rs.getString(2),
                rs.getString(3), rs.getString(4)), id);
    }

    @Transactional
    void changePassword(UUID id, String token, String currentPassword, String newPassword) {
        if (currentPassword.getBytes(StandardCharsets.UTF_8).length > 72
                || newPassword.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Passwords must not exceed 72 UTF-8 bytes");
        }
        var current = jdbc.queryForObject("select password_hash from customer_accounts where id = ? for update",
                String.class, id);
        var validSession = Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from customer_sessions s join customer_accounts a on a.id = s.customer_id
                    where s.token_hash = ? and s.customer_id = ? and s.expires_at > now() and a.enabled
                        and (a.email_verified or a.phone_verified) and a.security_version = s.security_version)
                """, Boolean.class, CustomerIdentity.hash(token), id));
        if (!validSession) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Customer sign-in required");
        if (current == null || !passwords.matches(currentPassword, current)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Current password is incorrect");
        }
        jdbc.update("""
                update customer_accounts set password_hash = ?, security_version = security_version + 1,
                    updated_at = now() where id = ?
                """, passwords.encode(newPassword), id);
        jdbc.update("delete from customer_sessions where customer_id = ?", id);
    }

    static String normalize(String value) {
        var trimmed = value.trim();
        if (trimmed.contains("@")) return trimmed.toLowerCase(Locale.ROOT);
        var phone = trimmed.replaceAll("[ ()-]", "");
        return phone.matches("[0-9]{8}") ? "+965" + phone : phone;
    }

    @Scheduled(fixedDelay = 60000, initialDelay = 60000)
    void cleanup() {
        jdbc.update("delete from customer_sessions where expires_at <= now()");
    }
}

@Component
class CustomerLoginLimits {
    private final JdbcTemplate jdbc;

    CustomerLoginLimits(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    long record(String address, String identifier) {
        long retry = 0;
        for (var entry : new String[][] { { "IP", address }, { "IDENTIFIER", identifier } }) {
            var value = jdbc.queryForObject("""
                    with saved as (
                        insert into customer_login_limits (kind, key_hash, attempts, updated_at)
                        values (?, ?, array[clock_timestamp()], clock_timestamp())
                        on conflict (kind, key_hash) do update set
                            attempts = array(select attempt from unnest(array_append(
                                customer_login_limits.attempts, clock_timestamp())) as attempt
                                where attempt > clock_timestamp() - interval '5 minutes'
                                order by attempt desc limit 11),
                            updated_at = clock_timestamp()
                        returning attempts
                    )
                    select case when cardinality(attempts) <= 10 then 0 else
                        greatest(1, ceil(extract(epoch from
                            (attempts[10] + interval '5 minutes' - clock_timestamp()))))::bigint end
                    from saved
                    """, Long.class, entry[0], CustomerIdentity.hash(entry[1]));
            if (value == null) throw new IllegalStateException("Customer login limit result missing");
            retry = Math.max(retry, value);
        }
        return retry;
    }

    @Scheduled(fixedDelay = 60000, initialDelay = 60000)
    void cleanup() {
        jdbc.update("delete from customer_login_limits where updated_at < now() - interval '10 minutes'");
    }
}
