package com.store.identity;

import java.util.List;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class SessionController {
    record CsrfResponse(String headerName, String token) {}
    record CurrentStaff(String email, String displayName, List<String> roles) {}

    private final JdbcTemplate jdbc;

    SessionController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/api/session/csrf")
    CsrfResponse csrf(CsrfToken token) {
        return new CsrfResponse(token.getHeaderName(), token.getToken());
    }

    /** Current staff member and roles, for UI navigation. The server still enforces every endpoint's roles. */
    @GetMapping("/api/admin/me")
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER','ASSOCIATE')")
    ResponseEntity<CurrentStaff> me(Authentication authentication) {
        var staff = jdbc.query("""
                select u.email, u.display_name, coalesce(array_agg(r.role_code order by r.role_code)
                    filter (where r.role_code is not null), '{}')
                from users u left join user_roles r on r.user_id = u.id
                where u.email = lower(?) and u.enabled group by u.email, u.display_name
                """, (rs, row) -> new CurrentStaff(rs.getString(1), rs.getString(2),
                List.of((String[]) rs.getArray(3).getArray())), authentication.getName())
                .stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Staff access required"));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(staff);
    }
}
