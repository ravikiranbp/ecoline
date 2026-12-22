package com.store.manager_sync;

import java.math.BigDecimal;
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
class ManagerSyncController {
    enum OutboxStatus { PENDING, IN_PROGRESS, RETRY, SUCCEEDED, DEAD_LETTER }
    enum StockStatus { IN_SYNC, SUSPECTED, DRIFT, MISSING_IN_MANAGER, SKIPPED_PENDING_SYNC, RESERVED_EXCEEDS_MANAGER }
    record OutboxEntry(UUID id, UUID sourceId, String reference, OutboxStatus status, int attempts,
                       Instant nextAttemptAt, Integer lastHttpStatus, String lastError, Instant createdAt) {}
    record OutboxPage(List<OutboxEntry> items, UUID nextCursor) {}
    record StockEntry(UUID productId, UUID managerItemKey, BigDecimal managerQty, long localQty, StockStatus status,
                      int consecutiveMismatches, Instant firstMismatchAt, Instant lastCheckedAt) {}
    record StockPage(List<StockEntry> items, UUID nextCursor) {}
    record Status(boolean enabled, boolean stockMaster, long intervalMinutes) {}
    record Requeue(@NotBlank @Size(max = 300) String reason) {}

    private final JdbcTemplate jdbc;
    private final ManagerProperties properties;
    private final StaffIdentity identities;
    private final AuditWriter audit;

    ManagerSyncController(JdbcTemplate jdbc, ManagerProperties properties, StaffIdentity identities, AuditWriter audit) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.identities = identities;
        this.audit = audit;
    }

    @GetMapping("/api/admin/manager-sync/status")
    @PreAuthorize("hasRole('ADMIN')")
    ResponseEntity<Status> status() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Status(properties.enabled(), properties.stockMaster(),
                properties.reconcileInterval().toMinutes()));
    }

    @GetMapping("/api/admin/manager-sync/outbox")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    ResponseEntity<OutboxPage> outbox(@RequestParam(required = false) OutboxStatus status,
                                      @RequestParam(required = false) UUID after) {
        var name = status == null ? null : status.name();
        var rows = jdbc.query("""
                select id, source_id, payload ->> 'orderNumber', status, attempts, next_attempt_at,
                    last_http_status, last_error, created_at
                from manager_sync_outbox
                where (?::text is null or status = ?) and (?::uuid is null or id > ?::uuid)
                order by id limit 51
                """, (rs, row) -> new OutboxEntry(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                rs.getString(3), OutboxStatus.valueOf(rs.getString(4)), rs.getInt(5),
                rs.getTimestamp(6).toInstant(), (Integer) rs.getObject(7), rs.getString(8),
                rs.getTimestamp(9).toInstant()), name, name, after, after);
        var items = rows.size() > 50 ? rows.subList(0, 50) : rows;
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new OutboxPage(List.copyOf(items), rows.size() > 50 ? items.getLast().id() : null));
    }

    /** Requeues a dead-letter entry. Safe because each attempt PUTs the same idempotency key. */
    @PostMapping("/api/admin/manager-sync/outbox/{id}/requeue")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    ResponseEntity<Void> requeue(@PathVariable UUID id, @Valid @RequestBody Requeue request,
                                 Authentication authentication) {
        var current = jdbc.query("select status from manager_sync_outbox where id = ? for update",
                (rs, row) -> rs.getString(1), id).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Outbox entry not found"));
        if (!"DEAD_LETTER".equals(current)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Only dead-letter entries can be requeued");
        }
        var actor = identities.actor(authentication);
        jdbc.update("""
                update manager_sync_outbox set status = 'PENDING', attempts = 0, next_attempt_at = now(),
                    updated_at = now() where id = ?
                """, id);
        audit.managerSyncRequeued(actor.id(), id, current, request.reason().trim());
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @GetMapping("/api/admin/manager-sync/reconciliation")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    ResponseEntity<StockPage> reconciliation(@RequestParam(required = false) StockStatus status,
                                             @RequestParam(required = false) UUID after) {
        var name = status == null ? null : status.name();
        var rows = jdbc.query("""
                select product_id, manager_item_key, manager_qty, local_qty, status, consecutive_mismatches,
                    first_mismatch_at, last_checked_at
                from manager_stock_reconciliation
                where (?::text is null or status = ?) and (?::uuid is null or product_id > ?::uuid)
                order by product_id limit 51
                """, (rs, row) -> {
                    var first = rs.getTimestamp(7);
                    return new StockEntry(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                            rs.getBigDecimal(3), rs.getLong(4), StockStatus.valueOf(rs.getString(5)), rs.getInt(6),
                            first == null ? null : first.toInstant(), rs.getTimestamp(8).toInstant());
                }, name, name, after, after);
        var items = rows.size() > 50 ? rows.subList(0, 50) : rows;
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new StockPage(List.copyOf(items), rows.size() > 50 ? items.getLast().productId() : null));
    }
}
