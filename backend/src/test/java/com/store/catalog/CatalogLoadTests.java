package com.store.catalog;

import java.net.URI;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "EUROLINE_LOAD_TEST", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "server.servlet.session.cookie.secure=false")
class CatalogLoadTests {
    @Autowired JdbcTemplate jdbc;
    @LocalServerPort int port;

    @Test
    void catalogHandlesThirtyRequestsPerSecond() throws Exception {
        var category = UUID.randomUUID();
        jdbc.update("insert into categories (id, slug, name) values (?, ?, ?)",
                category, "load-" + category, "Load test");
        try {
            jdbc.update("""
                    insert into products (id, category_id, sku, name, description, storefront_channel, active)
                    select gen_random_uuid(), ?, ? || n, 'Test product ' || n,
                           repeat('Specifications ', 10), 'BOTH', true
                    from generate_series(1, 600) n
                    """, category, category.toString());
            jdbc.update("""
                    insert into product_prices (product_id, channel, min_quantity, unit_price)
                    select id, 'RETAIL', 1, 123.450 from products where category_id = ?
                    """, category);

            var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
            var request = HttpRequest.newBuilder(URI.create(
                    "http://127.0.0.1:" + port + "/api/products?categoryId=" + category))
                    .timeout(Duration.ofSeconds(10)).GET().build();
            assertEquals(200, client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode());
            var compressed = client.send(HttpRequest.newBuilder(request.uri())
                    .header("Accept-Encoding", "gzip").GET().build(), HttpResponse.BodyHandlers.ofByteArray());
            assertEquals(200, compressed.statusCode());
            assertEquals("gzip", compressed.headers().firstValue("Content-Encoding").orElse(""));
            var latencies = new ConcurrentLinkedQueue<Long>();
            var failures = new ConcurrentLinkedQueue<String>();
            var executor = Executors.newScheduledThreadPool(10);
            long start = System.nanoTime();
            try {
                for (int i = 0; i < 900; i++) {
                    executor.schedule(() -> {
                        long requestStart = System.nanoTime();
                        try {
                            var response = client.send(request, HttpResponse.BodyHandlers.discarding());
                            if (response.statusCode() != 200) failures.add("HTTP " + response.statusCode());
                        } catch (IOException exception) {
                            failures.add(exception.getClass().getSimpleName());
                        } catch (InterruptedException exception) {
                            failures.add(exception.getClass().getSimpleName());
                            Thread.currentThread().interrupt();
                        } finally {
                            latencies.add(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - requestStart));
                        }
                    }, i * 1_000_000_000L / 30, TimeUnit.NANOSECONDS);
                }
            } finally {
                executor.shutdown();
            }
            if (!executor.awaitTermination(90, TimeUnit.SECONDS)) {
                executor.shutdownNow();
                assertTrue(executor.awaitTermination(15, TimeUnit.SECONDS), "Load test workers did not stop");
                fail("Load test timed out");
            }
            double elapsed = (System.nanoTime() - start) / 1_000_000_000.0;
            var sorted = new ArrayList<>(latencies);
            Collections.sort(sorted);
            assertEquals(900, sorted.size());
            long p95 = sorted.get((int) Math.ceil(sorted.size() * .95) - 1);
            long p99 = sorted.get((int) Math.ceil(sorted.size() * .99) - 1);
            System.out.printf("Catalog load: requests=%d errors=%d elapsed=%.2fs rate=%.2f/s p95=%dms p99=%dms%n",
                    sorted.size(), failures.size(), elapsed, sorted.size() / elapsed, p95, p99);
            assertTrue(failures.isEmpty(), "Request errors: " + failures);
            assertTrue(sorted.size() / elapsed >= 27.8, "Sustained rate below 27.8 requests/second");
            assertTrue(p95 <= 500, "Local p95 exceeded 500ms");
        } finally {
            jdbc.update("delete from product_prices where product_id in (select id from products where category_id = ?)",
                    category);
            jdbc.update("delete from products where category_id = ?", category);
            jdbc.update("delete from categories where id = ?", category);
        }
    }
}
