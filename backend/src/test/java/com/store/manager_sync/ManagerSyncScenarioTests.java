package com.store.manager_sync;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import com.store.ordering.OrderConfirmed;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Manager.io sync scenarios against a stubbed API2: duplicate retries (same key, same body, one resource), duplicate
 * event delivery, dead letters, and stale or drifting inventory reads. Each subclass supplies a stub and runs in its
 * own throwaway PostgreSQL schema, so it does not affect other integration tests.
 */
@SpringBootTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
abstract class ManagerSyncScenarioTests {
    static final String API_KEY = "test-api-key";
    static final UUID CUSTOMER_KEY = UUID.fromString("11111111-1111-1111-1111-111111111111");

    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate transactions;
    @Autowired ApplicationEventPublisher events;
    @Autowired ManagerSyncEnqueuer enqueuer;
    @Autowired ManagerOutboxProcessor processor;
    @Autowired ManagerStockReconciler reconciler;
    @Autowired com.store.inventory.InventoryService inventory;
    @Autowired ManagerProperties properties;
    @Autowired JsonMapper json;

    abstract ManagerStub stub();

    abstract String schema();

    static String newSchema() {
        return "manager_sync_it_" + Long.toHexString(ThreadLocalRandom.current().nextLong() & Long.MAX_VALUE);
    }

    static void register(DynamicPropertyRegistry registry, ManagerStub stub, String schema) {
        // Isolated schema first, then public so shared extensions (e.g. pg_trgm) stay visible.
        registry.add("spring.datasource.hikari.connection-init-sql", () -> "set search_path to " + schema + ", public");
        registry.add("spring.flyway.default-schema", () -> schema);
        registry.add("spring.flyway.schemas", () -> schema);
        registry.add("store.manager.enabled", () -> "true");
        registry.add("store.manager.api-url", stub::apiUrl);
        registry.add("store.manager.api-key", () -> API_KEY);
        registry.add("store.manager.retail-customer-key", CUSTOMER_KEY::toString);
        registry.add("store.manager.reconcile-interval", () -> "PT1H");
        registry.add("store.manager.reconcile-initial-delay", () -> "PT1H");
        registry.add("store.manager.outbox-initial-delay", () -> "PT1H");
    }

    UUID productA;
    UUID productB;
    UUID productC;
    final UUID itemKeyA = UUID.randomUUID();
    final UUID itemKeyB = UUID.randomUUID();
    final UUID itemKeyC = UUID.randomUUID();

    @BeforeEach
    void seed() {
        stub().reset();
        jdbc.update("truncate manager_stock_reconciliation, manager_item_mappings");
        // Retire rows left by other scenarios so they cannot consume this scenario's stubbed responses.
        jdbc.update("""
                update manager_sync_outbox set status = 'DEAD_LETTER', lease_owner = null, lease_until = null
                where status in ('PENDING', 'RETRY', 'IN_PROGRESS')
                """);
        if (productA != null) return;
        var category = UUID.randomUUID();
        jdbc.update("insert into categories (id, slug, name) values (?, ?, 'Test')", category, "c" + category.toString().substring(0, 8));
        productA = product(category, "SYNC-A");
        productB = product(category, "SYNC-B");
        productC = product(category, "SYNC-C");
        jdbc.update("insert into inventory (product_id, on_hand_qty) values (?, 5), (?, 9), (?, 3)",
                productA, productB, productC);
    }

    private void map() {
        jdbc.update("insert into manager_item_mappings (product_id, manager_item_key) values (?, ?), (?, ?), (?, ?)",
                productA, itemKeyA, productB, itemKeyB, productC, itemKeyC);
    }

    private UUID product(UUID category, String sku) {
        var id = UUID.randomUUID();
        jdbc.update("""
                insert into products (id, category_id, sku, name, active, storefront_channel)
                values (?, ?, ?, ?, true, 'RETAIL')
                """, id, category, sku, sku + " item");
        return id;
    }

    private OrderConfirmed order(UUID productId) {
        return new OrderConfirmed(UUID.randomUUID(), "ORD-" + UUID.randomUUID().toString().substring(0, 8),
                Instant.parse("2026-12-18T21:30:00Z"), new BigDecimal("24.500"),
                List.of(new OrderConfirmed.Line(productId, "SYNC-B", "SYNC-B item", 2,
                        new BigDecimal("12.250"), new BigDecimal("24.500"))));
    }

    private void makeDue() {
        jdbc.update("update manager_sync_outbox set next_attempt_at = now() where status in ('PENDING', 'RETRY')");
    }

    private String status(UUID orderId) {
        return jdbc.queryForObject("select status from manager_sync_outbox where source_id = ?", String.class, orderId);
    }

    @Test
    void retriesReuseTheSameKeyAndBodySoManagerHoldsOneInvoice() throws Exception {
        map();
        var order = order(productB);
        // The first two responses simulate Manager failing (possibly after saving) and a gateway timeout.
        stub().putStatuses(500, 504, 200);
        assertTrue(enqueuer.enqueue(order));
        assertFalse(enqueuer.enqueue(order), "duplicate event delivery must not enqueue twice");

        processor.process();
        assertEquals("RETRY", status(order.orderId()));
        assertTrue(jdbc.queryForObject("select next_attempt_at > now() + interval '20 seconds' from manager_sync_outbox where source_id = ?",
                Boolean.class, order.orderId()), "first retry waits about 30 seconds");
        makeDue();
        processor.process();
        assertEquals("RETRY", status(order.orderId()));
        long secondDelay = jdbc.queryForObject("""
                select extract(epoch from next_attempt_at - updated_at)::bigint from manager_sync_outbox where source_id = ?
                """, Long.class, order.orderId());
        assertTrue(secondDelay >= 47 && secondDelay <= 73, "second retry backs off exponentially: " + secondDelay);
        makeDue();
        processor.process();
        assertEquals("SUCCEEDED", status(order.orderId()));
        processor.process();

        var puts = stub().requests().stream().filter(request -> request.method().equals("PUT")).toList();
        assertEquals(3, puts.size());
        var expectedPath = "/api2/sales-invoice-form/" + ManagerSyncEnqueuer.invoiceKey(order.orderId());
        assertTrue(puts.stream().allMatch(request -> request.path().equals(expectedPath)), "every retry targets one key");
        assertEquals(1, puts.stream().map(ManagerStub.Recorded::body).distinct().count(), "every retry sends the same body");
        assertTrue(puts.stream().allMatch(request -> API_KEY.equals(request.apiKey())), "X-API-KEY header is sent");
        var form = json.readTree(puts.getFirst().body());
        assertEquals("2026-12-19", form.get("IssueDate").asString(), "issue date uses Kuwait time");
        assertEquals(CUSTOMER_KEY.toString(), form.get("Customer").asString());
        assertEquals(itemKeyB.toString(), form.get("Lines").get(0).get("Item").asString());
        assertEquals(0, new BigDecimal("12.250").compareTo(form.get("Lines").get(0).get("SalesUnitPrice").decimalValue()));
        assertEquals(List.of("RETRY", "RETRY", "SUCCEEDED"), jdbc.queryForList("""
                select a.outcome from manager_sync_attempts a join manager_sync_outbox o on o.id = a.outbox_id
                where o.source_id = ? order by a.attempt
                """, String.class, order.orderId()));
    }

    @Test
    void publishedEventIsEnqueuedOnceThroughTheModulithListener() throws Exception {
        var order = order(productB);
        transactions.executeWithoutResult(status -> {
            events.publishEvent(order);
            events.publishEvent(order);
        });
        ManagerStub.await(Duration.ofSeconds(10), () -> jdbc.queryForObject("""
                select count(*) from event_publication where completion_date is not null and serialized_event like ?
                """, Integer.class, "%" + order.orderId() + "%") == 2);
        assertEquals(1, jdbc.queryForObject("select count(*) from manager_sync_outbox where source_id = ?",
                Integer.class, order.orderId()));
    }

    @Test
    void missingMappingAndClientErrorsDeadLetterWithoutRetrying() {
        var unmapped = order(productB);
        enqueuer.enqueue(unmapped);
        processor.process();
        assertEquals("DEAD_LETTER", status(unmapped.orderId()));
        assertTrue(jdbc.queryForObject("select last_error from manager_sync_outbox where source_id = ?", String.class,
                unmapped.orderId()).contains("SYNC-B"));
        assertTrue(stub().requests().isEmpty(), "nothing is sent without a mapping");

        map();
        stub().putStatuses(400);
        var rejected = order(productB);
        enqueuer.enqueue(rejected);
        processor.process();
        assertEquals("DEAD_LETTER", status(rejected.orderId()));
        assertEquals(400, jdbc.queryForObject("select last_http_status from manager_sync_outbox where source_id = ?",
                Integer.class, rejected.orderId()));
    }

    @Test
    void staleReadIsNotReportedAsDriftAndLocalStockIsNeverChanged() {
        map();
        String a = itemKeyA.toString();
        stub().inventoryBodies(
                "{\"inventoryItems\":[{\"key\":\"" + a + "\",\"QtyOnHand\":4}]}",   // stale read
                "{\"inventoryItems\":[{\"key\":\"" + a + "\",\"QtyOnHand\":5}]}",   // caught up
                "{\"inventoryItems\":[{\"key\":\"" + a + "\",\"QtyOnHand\":7}]}",   // real drift...
                "{\"inventoryItems\":[{\"key\":\"" + a + "\",\"QtyOnHand\":7}]}",   // ...confirmed
                "{\"unexpected\":true}");                                              // unknown shape
        assertTrue(reconciler.reconcile());
        assertEquals("SUSPECTED", stockStatus(productA));
        assertTrue(reconciler.reconcile());
        assertEquals("IN_SYNC", stockStatus(productA));
        assertTrue(reconciler.reconcile());
        assertEquals("SUSPECTED", stockStatus(productA));
        assertTrue(reconciler.reconcile());
        assertEquals("DRIFT", stockStatus(productA));
        assertEquals(new BigDecimal("7.000"), jdbc.queryForObject(
                "select manager_qty from manager_stock_reconciliation where product_id = ?", BigDecimal.class, productA));
        assertFalse(reconciler.reconcile(), "unrecognised response is rejected");
        assertEquals("DRIFT", stockStatus(productA), "a failed poll leaves the last result unchanged");
        assertEquals(5L, jdbc.queryForObject("select on_hand_qty from inventory where product_id = ?", Long.class, productA));
        assertEquals("MISSING_IN_MANAGER", stockStatus(productC));
        var get = stub().requests().stream().filter(request -> request.method().equals("GET")).findFirst().orElseThrow();
        assertEquals(API_KEY, get.apiKey());
        assertTrue(get.query().contains("skip=0") && get.query().contains("pageSize=" + ManagerStockReconciler.PAGE_SIZE));
    }

    @Test
    void productsWithUnsentInvoicesAreSkipped() {
        map();
        stub().putStatuses(503);
        enqueuer.enqueue(order(productB));
        stub().inventoryBodies("{\"inventoryItems\":[{\"key\":\"" + itemKeyB + "\",\"QtyOnHand\":1}]}");
        assertTrue(reconciler.reconcile());
        assertEquals("SKIPPED_PENDING_SYNC", stockStatus(productB));
        assertEquals(0, jdbc.queryForObject("select consecutive_mismatches from manager_stock_reconciliation where product_id = ?",
                Integer.class, productB));
    }

    @Test
    void stockMasterAppliesConfirmedManagerQuantitiesWithoutRemovingReservations() {
        map();
        jdbc.update("update inventory set on_hand_qty = 5, reserved_qty = 0, online_buffer = 0 where product_id = ?", productA);
        jdbc.update("update inventory set on_hand_qty = 3, reserved_qty = 3, online_buffer = 0 where product_id = ?", productC);
        var body = "{\"inventoryItems\":[{\"key\":\"" + itemKeyA + "\",\"QtyOnHand\":8},"
                + "{\"key\":\"" + itemKeyC + "\",\"QtyOnHand\":1}]}";
        stub().inventoryBodies(body, body, body);

        assertTrue(reconciler.reconcile(true));
        assertEquals(5L, onHand(productA), "a single poll is never applied");
        assertTrue(reconciler.reconcile(true));
        assertEquals(8L, onHand(productA), "a quantity confirmed by two polls is applied");
        assertEquals("IN_SYNC", stockStatus(productA));
        assertEquals(3L, onHand(productC), "units reserved for unpaid website orders are never removed");
        assertEquals("RESERVED_EXCEEDS_MANAGER", stockStatus(productC));
        assertEquals(3L, jdbc.queryForObject("""
                select on_hand_delta from inventory_ledger where product_id = ? and action = 'EXTERNAL_SYNC'
                """, Long.class, productA));
        assertEquals(1, jdbc.queryForObject("""
                select count(*) from audit_logs where entity_id = ? and action = 'INVENTORY_EXTERNAL_SYNC'
                """, Integer.class, productA));

        assertTrue(reconciler.reconcile(true));
        assertEquals(1, jdbc.queryForObject("""
                select count(*) from inventory_ledger where product_id = ? and action = 'EXTERNAL_SYNC'
                """, Integer.class, productA), "an unchanged quantity is not re-applied");
        assertEquals("RESERVED_EXCEEDS_MANAGER", stockStatus(productC));

        // The online buffer keeps units back from website sale without changing physical stock.
        jdbc.update("update inventory set online_buffer = 8 where product_id = ?", productA);
        assertEquals(0L, inventory.available(productA));
        assertFalse(inventory.inStock(List.of(productA)).get(productA));
        jdbc.update("update inventory set online_buffer = 7 where product_id = ?", productA);
        assertEquals(1L, inventory.available(productA));
        jdbc.update("update inventory set online_buffer = 0 where product_id = ?", productA);

        // In stock-master mode, mapped products can only be restocked or corrected in Manager.io.
        jdbc.update("delete from manager_item_mappings where product_id = ?", productB);
        var current = properties;
        assertEquals(java.util.Set.of(), new ManagerStockAuthority(current, jdbc).managedProducts(List.of(productA)),
                "without stock-master mode local adjustments stay allowed");
        var master = new ManagerStockAuthority(new ManagerProperties(current.enabled(), current.apiUrl(), current.apiKey(),
                current.retailCustomerKey(), current.reconcileInterval(), true), jdbc);
        assertEquals(java.util.Set.of(productA), master.managedProducts(List.of(productA, productB)));
        // Restore the shared fixture for other scenarios.
        jdbc.update("update inventory set on_hand_qty = 5 where product_id = ?", productA);
        jdbc.update("update inventory set reserved_qty = 0 where product_id = ?", productC);
    }

    private long onHand(UUID productId) {
        return jdbc.queryForObject("select on_hand_qty from inventory where product_id = ?", Long.class, productId);
    }

    private String stockStatus(UUID productId) {
        return jdbc.queryForObject("select status from manager_stock_reconciliation where product_id = ?",
                String.class, productId);
    }

    @AfterAll
    void dropSchema() {
        stub().close();
        jdbc.execute("drop schema if exists " + schema() + " cascade");
    }
}
