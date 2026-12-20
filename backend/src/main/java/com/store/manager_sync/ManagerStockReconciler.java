package com.store.manager_sync;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.store.inventory.InventoryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Polls Manager inventory items and reports stock drift for mapped products. It never modifies local stock: stock
 * authority between this store and Manager has not been agreed.
 *
 * Stale reads are tolerated: products with unsent or recently sent invoices are skipped, and a mismatch is reported
 * as DRIFT only after it is observed in two consecutive polls.
 */
@Component
class ManagerStockReconciler {
    private static final Logger log = LoggerFactory.getLogger(ManagerStockReconciler.class);
    static final int PAGE_SIZE = 100;
    static final int MAX_ITEMS = 20_000;
    static final int CONFIRMATIONS = 2;
    private static final long ADVISORY_LOCK = 0x4D414E4147455231L;
    private record Mapping(UUID productId, UUID itemKey) {}

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final ManagerApi2Client client;
    private final ManagerProperties properties;
    private final InventoryService inventory;
    private final JsonMapper json;

    ManagerStockReconciler(JdbcTemplate jdbc, TransactionTemplate transactions, ManagerApi2Client client,
                           ManagerProperties properties, InventoryService inventory, JsonMapper json) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.client = client;
        this.properties = properties;
        this.inventory = inventory;
        this.json = json;
    }

    @Scheduled(fixedDelayString = "${store.manager.reconcile-interval}",
            initialDelayString = "${store.manager.reconcile-initial-delay:PT1M}")
    void scheduled() {
        if (properties.enabled()) reconcile();
    }

    boolean reconcile() {
        final Map<UUID, BigDecimal> managerQty;
        try {
            managerQty = fetchQuantities();
        } catch (RestClientException | IllegalStateException exception) {
            log.warn("event=manager_reconcile_failed error={} message={}", exception.getClass().getSimpleName(),
                    exception.getMessage());
            return false;
        }
        var applied = transactions.execute(status -> {
            if (!Boolean.TRUE.equals(jdbc.queryForObject("select pg_try_advisory_xact_lock(?)", Boolean.class, ADVISORY_LOCK))) {
                return false;
            }
            apply(managerQty);
            return true;
        });
        return Boolean.TRUE.equals(applied);
    }

    private void apply(Map<UUID, BigDecimal> managerQty) {
        var mappings = jdbc.query("select product_id, manager_item_key from manager_item_mappings",
                (rs, row) -> new Mapping(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)));
        var local = inventory.onHand(mappings.stream().map(Mapping::productId).toList());
        int drift = 0;
        for (var mapping : mappings) {
            var localQty = local.get(mapping.productId());
            if (pendingSync(mapping.productId())) {
                save(mapping, managerQty.get(mapping.itemKey()), localQty, "SKIPPED_PENDING_SYNC", false);
                continue;
            }
            var remote = managerQty.get(mapping.itemKey());
            if (remote == null) {
                drift += save(mapping, null, localQty, "MISSING_IN_MANAGER", true) ? 1 : 0;
            } else if (remote.compareTo(BigDecimal.valueOf(localQty)) == 0) {
                save(mapping, remote, localQty, "IN_SYNC", false);
            } else {
                drift += save(mapping, remote, localQty, "DRIFT", true) ? 1 : 0;
            }
        }
        jdbc.update("delete from manager_stock_reconciliation where product_id not in (select product_id from manager_item_mappings)");
        log.info("event=manager_reconcile_completed mapped={} manager_items={} drift={}", mappings.size(),
                managerQty.size(), drift);
    }

    /** Unsent invoices, or invoices sent within ten minutes, may not yet be reflected in Manager's quantities. */
    private boolean pendingSync(UUID productId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from manager_sync_outbox
                    where payload -> 'lines' @> jsonb_build_array(jsonb_build_object('productId', ?::text))
                    and (status <> 'SUCCEEDED' or completed_at > now() - interval '10 minutes'))
                """, Boolean.class, productId.toString()));
    }

    /** Returns true when the product is reported as drifted (mismatch confirmed by consecutive polls). */
    private boolean save(Mapping mapping, BigDecimal remote, long localQty, String observed, boolean mismatch) {
        record Previous(UUID itemKey, int mismatches, java.sql.Timestamp firstMismatchAt) {}
        var previous = jdbc.query("""
                select manager_item_key, consecutive_mismatches, first_mismatch_at
                from manager_stock_reconciliation where product_id = ?
                """, (rs, row) -> new Previous(rs.getObject(1, UUID.class), rs.getInt(2), rs.getTimestamp(3)),
                mapping.productId()).stream().findFirst().orElse(null);
        boolean continuing = previous != null && previous.itemKey().equals(mapping.itemKey()) && previous.mismatches() > 0;
        int mismatches = !mismatch ? 0 : continuing ? previous.mismatches() + 1 : 1;
        var status = !mismatch || mismatches >= CONFIRMATIONS ? observed : "SUSPECTED";
        var firstMismatchAt = !mismatch ? null
                : continuing ? previous.firstMismatchAt() : java.sql.Timestamp.from(java.time.Instant.now());
        jdbc.update("""
                insert into manager_stock_reconciliation (product_id, manager_item_key, manager_qty, local_qty, status,
                    consecutive_mismatches, first_mismatch_at, last_checked_at)
                values (?, ?, ?, ?, ?, ?, ?, now())
                on conflict (product_id) do update set manager_item_key = excluded.manager_item_key,
                    manager_qty = excluded.manager_qty, local_qty = excluded.local_qty, status = excluded.status,
                    consecutive_mismatches = excluded.consecutive_mismatches,
                    first_mismatch_at = excluded.first_mismatch_at, last_checked_at = now()
                """, mapping.productId(), mapping.itemKey(), remote, localQty, status, mismatches, firstMismatchAt);
        if (mismatch && !"SUSPECTED".equals(status)) {
            log.warn("event=manager_stock_drift product_id={} status={} manager_qty={} local_qty={}",
                    mapping.productId(), status, remote, localQty);
        }
        return mismatch && !"SUSPECTED".equals(status);
    }

    private Map<UUID, BigDecimal> fetchQuantities() {
        var result = new HashMap<UUID, BigDecimal>();
        for (int skip = 0; ; skip += PAGE_SIZE) {
            var items = items(json.readTree(client.inventoryItems(skip, PAGE_SIZE)));
            for (var item : items) {
                var key = field(item, "key").map(JsonNode::asString).map(UUID::fromString)
                        .orElseThrow(() -> new IllegalStateException("Inventory item without key"));
                var qty = field(item, "qtyOnHand").filter(JsonNode::isNumber).map(JsonNode::decimalValue)
                        .orElseThrow(() -> new IllegalStateException("Inventory item without numeric QtyOnHand"));
                result.put(key, qty);
            }
            if (items.size() < PAGE_SIZE) return result;
            if (result.size() >= MAX_ITEMS) throw new IllegalStateException("Too many Manager inventory items");
        }
    }

    /**
     * UNVERIFIED envelope: Manager documents query parameters and field names, not the response wrapper. Accepts a
     * top-level array or the single array property of a top-level object.
     */
    private static List<JsonNode> items(JsonNode root) {
        if (root.isArray()) return root.valueStream().toList();
        if (root.isObject()) {
            var arrays = root.propertyStream().map(Map.Entry::getValue).filter(JsonNode::isArray).toList();
            if (arrays.size() == 1) return arrays.getFirst().valueStream().toList();
        }
        throw new IllegalStateException("Unrecognised Manager inventory-items response shape");
    }

    private static Optional<JsonNode> field(JsonNode node, String name) {
        return node.propertyStream().filter(entry -> entry.getKey().equalsIgnoreCase(name))
                .map(Map.Entry::getValue).filter(value -> !value.isNull()).findFirst();
    }
}
