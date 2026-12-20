package com.store.ordering;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.store.audit.AuditWriter;
import com.store.identity.StaffIdentity;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class NotificationController {
    enum Status { PENDING, IN_PROGRESS, RETRY, DELIVERED, DEAD_LETTER, UNCERTAIN, CANCELLED }
    record Notification(UUID id, UUID orderId, String orderNumber, String recipientKind, String eventType,
                        Status status, int attempts, Instant nextRetryAt, Instant createdAt) {}
    record Page(List<Notification> items, UUID nextCursor) {}
    record CancelRequest(@NotBlank @Size(max = 300) String reason) {}

    private final JdbcTemplate jdbc;
    private final StaffIdentity identities;
    private final AuditWriter audit;

    NotificationController(JdbcTemplate jdbc, StaffIdentity identities, AuditWriter audit) {
        this.jdbc = jdbc;
        this.identities = identities;
        this.audit = audit;
    }

    @GetMapping("/api/admin/notifications")
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER')")
    @Transactional(readOnly = true)
    ResponseEntity<Page> list(@RequestParam(required = false) Status status,
                              @RequestParam(required = false) UUID after) {
        var rows = jdbc.query("""
                select n.id, n.order_id, o.order_number, n.recipient_kind, n.event_type,
                    n.sync_status, n.attempts, n.next_retry_at, n.created_at
                from notification_outbox n join orders o on o.id = n.order_id
                where (?::text is null or n.sync_status = ?)
                    and (?::uuid is null or n.id > ?::uuid)
                order by n.id limit 51
                """, (rs, row) -> {
                    var retry = rs.getTimestamp(8);
                    return new Notification(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                            rs.getString(3), rs.getString(4), rs.getString(5),
                            Status.valueOf(rs.getString(6)), rs.getInt(7),
                            retry == null ? null : retry.toInstant(), rs.getTimestamp(9).toInstant());
                }, status == null ? null : status.name(), status == null ? null : status.name(), after, after);
        var items = rows.size() > 50 ? rows.subList(0, 50) : rows;
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new Page(List.copyOf(items), rows.size() > 50 ? items.getLast().id() : null));
    }

    @PostMapping("/api/admin/notifications/{id}/cancel")
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER')")
    @Transactional
    ResponseEntity<Void> cancel(@PathVariable UUID id, @Valid @RequestBody CancelRequest request,
                                Authentication authentication) {
        var orderIds = jdbc.query("select order_id from notification_outbox where id = ?",
                (rs, row) -> rs.getObject(1, UUID.class), id);
        if (orderIds.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Notification not found");
        jdbc.queryForObject("select id from orders where id = ? for update", UUID.class, orderIds.getFirst());
        var statuses = jdbc.query("select sync_status from notification_outbox where id = ? for update",
                (rs, row) -> Status.valueOf(rs.getString(1)), id);
        if (statuses.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Notification not found");
        var status = statuses.getFirst();
        if (status == Status.CANCELLED) return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
        if (status != Status.PENDING && status != Status.RETRY && status != Status.DEAD_LETTER) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Only pending, retrying or dead-letter notifications can be cancelled");
        }
        var actor = identities.actor(authentication);
        jdbc.update("""
                update notification_outbox set sync_status = 'CANCELLED', next_retry_at = null,
                    lease_owner = null, lease_until = null, updated_at = now() where id = ?
                """, id);
        audit.notificationCancelled(actor.id(), actor.role(), id, status.name(), request.reason().trim());
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }
}
