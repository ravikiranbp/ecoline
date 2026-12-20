package com.store.identity;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class StaffIdentity {
    public record Actor(UUID id, String role) {}
    public record SessionStamp(String email, long securityVersion) {}
    private final JdbcTemplate jdbc;

    public StaffIdentity(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public SessionStamp sessionStamp(Authentication authentication) {
        return jdbc.query("select email, security_version from users where email = lower(?) and enabled",
                        (rs, row) -> new SessionStamp(rs.getString(1), rs.getLong(2)), authentication.getName())
                .stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Staff access required"));
    }

    /** Returns the stamps whose account is still enabled with an unchanged security version. */
    public Set<SessionStamp> activeSessions(Collection<SessionStamp> stamps) {
        if (stamps.isEmpty()) return Set.of();
        var emails = stamps.stream().map(SessionStamp::email).distinct().toArray(String[]::new);
        var current = Set.copyOf(jdbc.query("select email, security_version from users where enabled and email = any(?)",
                (rs, row) -> new SessionStamp(rs.getString(1), rs.getLong(2)), (Object) emails));
        return stamps.stream().filter(current::contains).collect(Collectors.toSet());
    }

    public Actor actor(Authentication authentication) {
        return jdbc.query("""
                select u.id, r.role_code from users u join user_roles r on r.user_id = u.id
                where u.email = lower(?) and u.enabled
                order by case r.role_code when 'ADMIN' then 1 when 'MANAGER' then 2 else 3 end
                limit 1
                """, (rs, row) -> new Actor(rs.getObject(1, UUID.class), rs.getString(2)),
                authentication.getName()).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Staff access required"));
    }
}
