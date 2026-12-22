package com.store.inventory;

import java.util.UUID;
import java.util.List;
import java.util.Map;
import java.util.HashMap;

import com.store.audit.AuditWriter;
import com.store.identity.StaffIdentity;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.web.server.ResponseStatusException;

@Service
public class InventoryService {
    public record Stock(long onHand, long reserved, long available) {}
    /** Result of an external stock sync; shortage = the external system has fewer units than are reserved. */
    public record SyncResult(long onHandBefore, long onHandAfter, long reserved, boolean changed, boolean shortage) {}
    public record OrderQuantity(UUID productId, long quantity) {}
    public enum OrderAction { RESERVE, CONFIRM, RELEASE, RECONFIRM }
    record StockItem(UUID productId, String sku, String name, boolean active,
                     long onHand, long reserved, long available, long onlineBuffer, String managedBy) {
        StockItem managedBy(String system) {
            return new StockItem(productId, sku, name, active, onHand, reserved, available, onlineBuffer, system);
        }
    }
    record StockPage(List<StockItem> items, UUID nextCursor) {}
    private final JdbcTemplate jdbc;
    private final AuditWriter audit;
    private final StaffIdentity identities;
    private final List<StockAuthority> authorities;

    public InventoryService(JdbcTemplate jdbc, AuditWriter audit, StaffIdentity identities,
                            List<StockAuthority> authorities) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.identities = identities;
        this.authorities = List.copyOf(authorities);
    }

    /** Units the website may sell: on hand minus reserved minus the per-product online buffer. */
    @Transactional(readOnly = true)
    public long available(UUID productId) {
        return jdbc.query("select greatest(on_hand_qty - reserved_qty - online_buffer, 0) from inventory where product_id = ?",
                (rs, row) -> rs.getLong(1), productId).stream().findFirst().orElse(0L);
    }

    /** Read-only on-hand quantities; products without an inventory row are reported as 0. */
    @Transactional(readOnly = true)
    public Map<UUID, Long> onHand(java.util.Collection<UUID> productIds) {
        var result = new HashMap<UUID, Long>();
        for (var id : productIds) result.put(id, 0L);
        if (productIds.isEmpty()) return result;
        new NamedParameterJdbcTemplate(jdbc).query("select product_id, on_hand_qty from inventory where product_id in (:ids)",
                new MapSqlParameterSource("ids", List.copyOf(productIds)),
                (org.springframework.jdbc.core.RowCallbackHandler) rs ->
                        result.put(rs.getObject(1, UUID.class), rs.getLong(2)));
        return result;
    }

    @Transactional(readOnly = true)
    public Map<UUID, Boolean> inStock(List<UUID> productIds) {
        if (productIds.isEmpty()) return Map.of();
        var result = new HashMap<UUID, Boolean>();
        new NamedParameterJdbcTemplate(jdbc).query("""
                select product_id, on_hand_qty - reserved_qty - online_buffer > 0 as in_stock
                from inventory where product_id in (:ids)
                """, new MapSqlParameterSource("ids", productIds),
                rs -> { result.put(rs.getObject("product_id", UUID.class), rs.getBoolean("in_stock")); });
        return result;
    }

    /** IDs of all products with unreserved stock (for the storefront "in stock only" filter). */
    public java.util.Set<UUID> inStockProducts() {
        return new java.util.HashSet<>(jdbc.queryForList(
                "select product_id from inventory where on_hand_qty - reserved_qty - online_buffer > 0", UUID.class));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void applyOrder(UUID orderId, List<OrderQuantity> quantities, OrderAction action, StaffIdentity.Actor actor) {
        if ((action == OrderAction.RESERVE && actor != null)
                || ((action == OrderAction.CONFIRM || action == OrderAction.RECONFIRM) && actor == null)) {
            throw new IllegalArgumentException("Invalid actor for inventory action");
        }
        lockCatalogRevision();
        for (var item : quantities.stream().sorted(java.util.Comparator.comparing(OrderQuantity::productId)).toList()) {
            if (item.quantity() < 1) throw new IllegalArgumentException("Invalid order quantity");
            long onHandDelta = action == OrderAction.CONFIRM || action == OrderAction.RECONFIRM ? -item.quantity() : 0;
            long reservedDelta = action == OrderAction.RESERVE ? item.quantity()
                    : action == OrderAction.RECONFIRM ? 0 : -item.quantity();
            RowMapper<Stock> mapper = (rs, row) -> new Stock(rs.getLong(1), rs.getLong(2),
                    rs.getLong(1) - rs.getLong(2));
            var rows = switch (action) {
                case RESERVE -> jdbc.query("""
                        update inventory set reserved_qty = reserved_qty + ?, version = version + 1, updated_at = now()
                        where product_id = ? and on_hand_qty - reserved_qty - online_buffer >= ?
                        returning on_hand_qty, reserved_qty
                        """, mapper, item.quantity(), item.productId(), item.quantity());
                case CONFIRM -> jdbc.query("""
                        update inventory set on_hand_qty = on_hand_qty - ?, reserved_qty = reserved_qty - ?,
                            version = version + 1, updated_at = now()
                        where product_id = ? and reserved_qty >= ?
                        returning on_hand_qty, reserved_qty
                        """, mapper, item.quantity(), item.quantity(), item.productId(), item.quantity());
                case RELEASE -> jdbc.query("""
                        update inventory set reserved_qty = reserved_qty - ?, version = version + 1, updated_at = now()
                        where product_id = ? and reserved_qty >= ?
                        returning on_hand_qty, reserved_qty
                        """, mapper, item.quantity(), item.productId(), item.quantity());
                case RECONFIRM -> jdbc.query("""
                        update inventory set on_hand_qty = on_hand_qty - ?, version = version + 1, updated_at = now()
                        where product_id = ? and on_hand_qty - reserved_qty >= ?
                        returning on_hand_qty, reserved_qty
                        """, mapper, item.quantity(), item.productId(), item.quantity());
            };
            if (rows.isEmpty()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        action == OrderAction.RECONFIRM
                                ? "Insufficient unreserved stock; resolve the payment manually"
                                : action == OrderAction.RESERVE ? "Requested quantity is not available"
                                : "Order reservation no longer matches inventory");
            }
            var after = rows.getFirst();
            jdbc.update("""
                    insert into inventory_ledger
                        (id, product_id, actor_user_id, action, on_hand_delta, reserved_delta,
                         on_hand_after, reserved_after, reason, order_id)
                    values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, UUID.randomUUID(), item.productId(), actor == null ? null : actor.id(), action.name(),
                    onHandDelta, reservedDelta, after.onHand(), after.reserved(), "Order " + action.name(), orderId);
            audit.orderStockChanged(actor == null ? null : actor.id(), actor == null ? null : actor.role(),
                    orderId, item.productId(), "INVENTORY_" + action.name(), after.onHand() - onHandDelta,
                    after.reserved() - reservedDelta, after.onHand(), after.reserved());
        }
    }

    @Transactional(readOnly = true)
    StockPage list(UUID after) {
        var rows = jdbc.query("""
                select p.id, p.sku, p.name, p.active, coalesce(i.on_hand_qty, 0), coalesce(i.reserved_qty, 0),
                       coalesce(i.online_buffer, 0)
                from products p left join inventory i on i.product_id = p.id
                where (?::uuid is null or p.id > ?::uuid) order by p.id limit 51
                """, (rs, row) -> new StockItem(rs.getObject(1, UUID.class), rs.getString(2),
                rs.getString(3), rs.getBoolean(4), rs.getLong(5), rs.getLong(6),
                rs.getLong(5) - rs.getLong(6), rs.getLong(7), null), after, after);
        var page = rows.size() > 50 ? rows.subList(0, 50) : rows;
        var managed = new HashMap<UUID, String>();
        var ids = page.stream().map(StockItem::productId).toList();
        for (var authority : authorities) {
            for (var id : authority.managedProducts(ids)) managed.putIfAbsent(id, authority.systemName());
        }
        var items = page.stream().map(item -> item.managedBy(managed.get(item.productId()))).toList();
        return new StockPage(items, rows.size() > 50 ? items.getLast().productId() : null);
    }

    @Transactional(readOnly = true)
    StockItem item(UUID productId) {
        var item = jdbc.query("""
                select p.id, p.sku, p.name, p.active, coalesce(i.on_hand_qty, 0), coalesce(i.reserved_qty, 0),
                       coalesce(i.online_buffer, 0)
                from products p left join inventory i on i.product_id = p.id where p.id = ?
                """, (rs, row) -> new StockItem(rs.getObject(1, UUID.class), rs.getString(2),
                rs.getString(3), rs.getBoolean(4), rs.getLong(5), rs.getLong(6),
                rs.getLong(5) - rs.getLong(6), rs.getLong(7), null), productId).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found"));
        return item.managedBy(stockManagedBy(productId).orElse(null));
    }

    /** Name of the external system that owns this product's stock, if any. */
    @Transactional(readOnly = true)
    public java.util.Optional<String> stockManagedBy(UUID productId) {
        return authorities.stream().filter(authority -> authority.managedProducts(List.of(productId)).contains(productId))
                .map(StockAuthority::systemName).findFirst();
    }

    @Transactional
    Stock adjust(UUID productId, long delta, String reason, Authentication authentication) {
        if (delta == 0 || reason.isBlank() || reason.length() > 1000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A non-zero adjustment and reason are required");
        }
        var actor = identities.actor(authentication);
        var owner = stockManagedBy(productId);
        if (owner.isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Stock for this product is managed in " + owner.get()
                    + ". Record the restock or correction there; the website picks it up on the next sync.");
        }
        lockCatalogRevision();
        if (!Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from products where id = ?)",
                Boolean.class, productId))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found");
        }
        jdbc.update("insert into inventory (product_id) values (?) on conflict do nothing", productId);
        var before = jdbc.queryForObject("""
                select on_hand_qty, reserved_qty from inventory where product_id = ? for update
                """, (rs, row) -> new Stock(rs.getLong(1), rs.getLong(2), rs.getLong(1) - rs.getLong(2)), productId);
        if (before == null) throw new IllegalStateException("Inventory row not found after creation");
        final long after;
        try {
            after = Math.addExact(before.onHand(), delta);
        } catch (ArithmeticException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Stock quantity exceeds the supported range", exception);
        }
        if (after < before.reserved()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Adjustment would reduce stock below reservations");
        }
        jdbc.update("""
                update inventory set on_hand_qty = on_hand_qty + ?, version = version + 1, updated_at = now()
                where product_id = ?
                """, delta, productId);
        jdbc.update("""
                insert into inventory_ledger
                    (id, product_id, actor_user_id, action, on_hand_delta, on_hand_after, reserved_after, reason)
                values (?, ?, ?, 'ADJUSTMENT', ?, ?, ?, ?)
                """, UUID.randomUUID(), productId, actor.id(), delta, after, before.reserved(), reason.trim());
        audit.inventoryAdjusted(actor.id(), actor.role(), productId, before.onHand(), after, before.reserved(), reason.trim());
        return new Stock(after, before.reserved(), after - before.reserved());
    }

    /**
     * Sets on-hand stock to an external system's quantity (e.g. Manager.io as stock master) as an audited delta.
     * Units reserved for unpaid website orders are never removed: if the external quantity is lower than the
     * reservations, on-hand is kept at the reserved amount and the result reports a shortage for staff follow-up.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public SyncResult syncOnHand(UUID productId, long externalQty, String source, java.math.BigDecimal rawQty) {
        if (externalQty < 0) throw new IllegalArgumentException("External quantity must not be negative");
        lockCatalogRevision();
        jdbc.update("insert into inventory (product_id) values (?) on conflict do nothing", productId);
        var before = jdbc.queryForObject("select on_hand_qty, reserved_qty from inventory where product_id = ? for update",
                (rs, row) -> new Stock(rs.getLong(1), rs.getLong(2), rs.getLong(1) - rs.getLong(2)), productId);
        if (before == null) throw new IllegalStateException("Inventory row not found after creation");
        var shortage = externalQty < before.reserved();
        var target = Math.max(externalQty, before.reserved());
        if (target == before.onHand()) return new SyncResult(before.onHand(), target, before.reserved(), false, shortage);
        var delta = target - before.onHand();
        jdbc.update("update inventory set on_hand_qty = ?, version = version + 1, updated_at = now() where product_id = ?",
                target, productId);
        jdbc.update("""
                insert into inventory_ledger
                    (id, product_id, actor_user_id, action, on_hand_delta, on_hand_after, reserved_after, reason)
                values (?, ?, null, 'EXTERNAL_SYNC', ?, ?, ?, ?)
                """, UUID.randomUUID(), productId, delta, target, before.reserved(),
                "Synced from " + source + " (external quantity " + rawQty.stripTrailingZeros().toPlainString() + ")");
        audit.inventorySynced(productId, source, before.onHand(), target, before.reserved(), rawQty);
        return new SyncResult(before.onHand(), target, before.reserved(), true, shortage);
    }

    /** Units held back from website sale (staff can still sell them in the shop). */
    @Transactional
    long setOnlineBuffer(UUID productId, long buffer, Authentication authentication) {
        if (buffer < 0 || buffer > 1_000_000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Buffer must be between 0 and 1000000");
        }
        var actor = identities.actor(authentication);
        lockCatalogRevision();
        if (!Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from products where id = ?)",
                Boolean.class, productId))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found");
        }
        jdbc.update("insert into inventory (product_id) values (?) on conflict do nothing", productId);
        var before = jdbc.queryForObject("select online_buffer from inventory where product_id = ? for update",
                Long.class, productId);
        if (before != null && before == buffer) return buffer;
        jdbc.update("update inventory set online_buffer = ?, version = version + 1, updated_at = now() where product_id = ?",
                buffer, productId);
        audit.inventoryBufferChanged(actor.id(), actor.role(), productId, before == null ? 0 : before, buffer);
        return buffer;
    }

    private void lockCatalogRevision() {
        jdbc.queryForObject("select revision from catalog_cache_revision where singleton = true for update", Long.class);
    }
}
