package com.store.identity;

import java.util.Locale;
import java.util.ArrayList;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.store.audit.AuditWriter;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@Service
class StaffService {
    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwords;
    private final AuditWriter audit;

    StaffService(JdbcTemplate jdbc, PasswordEncoder passwords, AuditWriter audit) {
        this.jdbc = jdbc;
        this.passwords = passwords;
        this.audit = audit;
    }

    @Transactional
    void bootstrap(StaffController.CreateStaffRequest request) {
        jdbc.execute("select pg_advisory_xact_lock(6048937587123)");
        var existing = jdbc.queryForObject("select exists(select 1 from users)", Boolean.class);
        if (!Boolean.FALSE.equals(existing)) {
            throw new IllegalStateException("Administrator bootstrap requires an empty users table");
        }
        var id = UUID.randomUUID();
        var email = request.email().trim().toLowerCase(Locale.ROOT);
        var displayName = request.displayName().trim();
        jdbc.update("insert into users (id, email, password_hash, display_name) values (?, ?, ?, ?)",
                id, email, passwords.encode(request.password()), displayName);
        jdbc.update("insert into user_roles (user_id, role_code) values (?, 'ADMIN')", id);
        audit.staffBootstrapped(id, email, displayName);
    }

    @Transactional
    StaffController.StaffResponse create(StaffController.CreateStaffRequest request, Authentication actor) {
        jdbc.execute("select pg_advisory_xact_lock(6048937587123)");
        var id = UUID.randomUUID();
        var email = request.email().trim().toLowerCase(Locale.ROOT);
        var displayName = request.displayName().trim();
        var actorId = administratorId(actor);
        jdbc.update("insert into users (id, email, password_hash, display_name) values (?, ?, ?, ?)",
                id, email, passwords.encode(request.password()), displayName);
        for (var role : request.roles()) {
            jdbc.update("insert into user_roles (user_id, role_code) values (?, ?)", id, role.name());
        }
        var roles = request.roles().stream().map(Enum::name).sorted().collect(Collectors.joining(","));
        audit.staffCreated(actorId, id, email, displayName, roles);
        return new StaffController.StaffResponse(id, email, displayName, true, Set.copyOf(request.roles()));
    }

    @Transactional(readOnly = true)
    StaffController.StaffResponse current(Authentication actor) {
        var user = jdbc.queryForObject("select id, email, display_name from users where email = lower(?)",
                (rs, row) -> new StaffController.StaffResponse(
                        rs.getObject("id", UUID.class), rs.getString("email"), rs.getString("display_name"), true,
                        actor.getAuthorities().stream()
                                .map(authority -> authority.getAuthority())
                                .filter(authority -> authority != null && authority.startsWith("ROLE_"))
                                .map(authority -> StaffController.Role.valueOf(authority.substring("ROLE_".length())))
                                .collect(Collectors.toUnmodifiableSet())),
                actor.getName());
        return java.util.Objects.requireNonNull(user);
    }

    @Transactional(readOnly = true)
    StaffController.StaffPage list(UUID after, int limit) {
        var ids = jdbc.query("""
                select id from users where (?::uuid is null or id > ?::uuid)
                order by id limit ?
                """, (rs, row) -> rs.getObject(1, UUID.class), after, after, limit + 1);
        var more = ids.size() > limit;
        var pageIds = more ? ids.subList(0, limit) : ids;
        var results = new ArrayList<StaffController.StaffResponse>();
        for (var id : pageIds) {
            results.add(find(id));
        }
        return new StaffController.StaffPage(results,
                more ? pageIds.get(pageIds.size() - 1) : null);
    }

    @Transactional
    StaffController.StaffResponse update(UUID id, StaffController.UpdateStaffRequest request,
                                         Authentication actor) {
        jdbc.execute("select pg_advisory_xact_lock(6048937587123)");
        var actorId = administratorId(actor);
        var before = find(id);
        if (before.enabled() && before.roles().contains(StaffController.Role.ADMIN)
                && (!request.enabled() || !request.roles().contains(StaffController.Role.ADMIN))) {
            var admins = jdbc.queryForObject("""
                    select count(*) from users u join user_roles r on r.user_id = u.id
                    where u.enabled and r.role_code = 'ADMIN'
                    """, Long.class);
            if (admins == null || admins <= 1) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "At least one enabled administrator is required");
            }
        }
        var beforeJson = snapshot(id);
        jdbc.update("""
                update users set display_name = ?, enabled = ?, updated_at = now(),
                    security_version = security_version + 1 where id = ?
                """,
                request.displayName().trim(), request.enabled(), id);
        if (request.password() != null) {
            jdbc.update("update users set password_hash = ? where id = ?", passwords.encode(request.password()), id);
        }
        jdbc.update("delete from user_roles where user_id = ?", id);
        for (var role : request.roles()) {
            jdbc.update("insert into user_roles (user_id, role_code) values (?, ?)", id, role.name());
        }
        jdbc.update("delete from spring_session where principal_name = ?", before.email());
        audit.staffUpdated(actorId, id, beforeJson, snapshot(id), request.password() != null);
        return find(id);
    }

    private StaffController.StaffResponse find(UUID id) {
        var matches = jdbc.query("select id, email, display_name, enabled from users where id = ?",
                (rs, row) -> new StaffController.StaffResponse(rs.getObject("id", UUID.class),
                        rs.getString("email"), rs.getString("display_name"), rs.getBoolean("enabled"),
                        Set.of()), id);
        if (matches.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Staff account not found");
        }

        var user = matches.getFirst();
        var roles = jdbc.query("select role_code from user_roles where user_id = ?",
                (rs, row) -> StaffController.Role.valueOf(rs.getString(1)), id);
        return new StaffController.StaffResponse(user.id(), user.email(), user.displayName(),
                user.enabled(), Set.copyOf(roles));
    }

    private UUID administratorId(Authentication actor) {
        return jdbc.query("""
                select u.id from users u join user_roles r on r.user_id = u.id
                where u.email = lower(?) and u.enabled and r.role_code = 'ADMIN'
                """, (rs, row) -> rs.getObject(1, UUID.class), actor.getName()).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Administrator access required"));
    }

    private String snapshot(UUID id) {
        return jdbc.queryForObject("""
                select jsonb_build_object('email', u.email, 'displayName', u.display_name,
                    'enabled', u.enabled, 'roles', coalesce(
                        (select jsonb_agg(r.role_code order by r.role_code)
                         from user_roles r where r.user_id = u.id), '[]'::jsonb))::text
                from users u where u.id = ?
                """, String.class, id);
    }
}
