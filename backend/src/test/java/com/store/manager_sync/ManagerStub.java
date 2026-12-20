package com.store.manager_sync;

import java.time.Duration;
import java.util.List;

/** Minimal Manager.io API2 stub used by {@link ManagerSyncScenarioTests}, implemented with WireMock or the JDK. */
interface ManagerStub extends AutoCloseable {
    record Recorded(String method, String path, String query, String apiKey, String body) {}

    /** Base URL ending in /api2. */
    String apiUrl();

    /** Responds to successive PUT /api2/sales-invoice-form/{key} calls with these statuses; the last one repeats. */
    void putStatuses(int... statuses);

    /** Responds to successive GET /api2/inventory-items calls with these JSON bodies; the last one repeats. */
    void inventoryBodies(String... bodies);

    List<Recorded> requests();

    void reset();

    @Override
    void close();

    static void await(Duration timeout, java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) throw new AssertionError("Condition not met within " + timeout);
            Thread.sleep(50);
        }
    }
}
