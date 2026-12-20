package com.store.manager_sync;

import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import com.store.ordering.OrderConfirmed;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.json.JsonMapper;

/** Enqueues confirmed orders. Duplicate event deliveries collapse onto the unique idempotency key. */
@Component
class ManagerSyncEnqueuer {
    private static final Logger log = LoggerFactory.getLogger(ManagerSyncEnqueuer.class);
    private final JdbcTemplate jdbc;
    private final ManagerProperties properties;
    private final JsonMapper json;

    ManagerSyncEnqueuer(JdbcTemplate jdbc, ManagerProperties properties, JsonMapper json) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.json = json;
    }

    static UUID invoiceKey(UUID orderId) {
        return UUID.nameUUIDFromBytes(("euroline:manager:sales-invoice:" + orderId).getBytes(StandardCharsets.UTF_8));
    }

    @ApplicationModuleListener
    void on(OrderConfirmed event) {
        enqueue(event);
    }

    boolean enqueue(OrderConfirmed event) {
        if (!properties.enabled()) return false;
        int inserted = jdbc.update("""
                insert into manager_sync_outbox (id, idempotency_key, operation, source_id, payload)
                values (?, ?, 'SALES_INVOICE_UPSERT', ?, ?::jsonb)
                on conflict (idempotency_key) do nothing
                """, UUID.randomUUID(), invoiceKey(event.orderId()), event.orderId(), json.writeValueAsString(event));
        log.info("event=manager_sync_enqueued order_id={} inserted={}", event.orderId(), inserted == 1);
        return inserted == 1;
    }
}

/**
 * Sends outbox rows to Manager outside request threads. Every attempt PUTs the same deterministic key with the same
 * body, so retries after timeouts or 5xx cannot create duplicates. Attempts are recorded in manager_sync_attempts.
 */
@Component
class ManagerOutboxProcessor {
    private static final Logger log = LoggerFactory.getLogger(ManagerOutboxProcessor.class);
    static final int MAX_ATTEMPTS = 10;
    private static final int BATCH = 5;
    private record Job(UUID id, UUID key, String payload, int attempts) {}
    private record Outcome(String status, Integer httpStatus, String error) {}

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final ManagerApi2Client client;
    private final ManagerProperties properties;
    private final JsonMapper json;
    private final String leaseOwner = ManagementFactory.getRuntimeMXBean().getName() + ":" + UUID.randomUUID();

    ManagerOutboxProcessor(JdbcTemplate jdbc, TransactionTemplate transactions, ManagerApi2Client client,
                           ManagerProperties properties, JsonMapper json) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.client = client;
        this.properties = properties;
        this.json = json;
    }

    @Scheduled(fixedDelayString = "${store.manager.outbox-poll-interval:PT15S}",
            initialDelayString = "${store.manager.outbox-initial-delay:PT20S}")
    void process() {
        if (!properties.enabled()) return;
        // Safe to retry: the PUT is idempotent by key.
        int recovered = jdbc.update("""
                update manager_sync_outbox set status = 'RETRY', lease_owner = null, lease_until = null,
                    next_attempt_at = now(), last_error = 'Worker lease expired; retrying', updated_at = now()
                where status = 'IN_PROGRESS' and lease_until < now()
                """);
        if (recovered > 0) log.warn("event=manager_sync_lease_expired count={}", recovered);
        for (var job : claim()) deliver(job);
    }

    private List<Job> claim() {
        return transactions.execute(status -> jdbc.query("""
                with due as (
                    select id from manager_sync_outbox
                    where status in ('PENDING', 'RETRY') and next_attempt_at <= now()
                    order by next_attempt_at, created_at for update skip locked limit ?
                )
                update manager_sync_outbox o set status = 'IN_PROGRESS', attempts = o.attempts + 1,
                    lease_owner = ?, lease_until = now() + interval '3 minutes', updated_at = now()
                from due where o.id = due.id
                returning o.id, o.idempotency_key, o.payload::text, o.attempts
                """, (rs, row) -> new Job(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                rs.getString(3), rs.getInt(4)), BATCH, leaseOwner));
    }

    private void deliver(Job job) {
        long started = System.nanoTime();
        var outcome = send(job);
        long durationMs = (System.nanoTime() - started) / 1_000_000;
        transactions.executeWithoutResult(status -> {
            int updated = jdbc.update("""
                    update manager_sync_outbox set status = ?, last_http_status = ?, last_error = ?,
                        next_attempt_at = case when ? = 'RETRY' then now() + (? * interval '1 second') else next_attempt_at end,
                        completed_at = case when ? = 'SUCCEEDED' then now() else null end,
                        lease_owner = null, lease_until = null, updated_at = now()
                    where id = ? and status = 'IN_PROGRESS' and lease_owner = ?
                    """, outcome.status(), outcome.httpStatus(), truncate(outcome.error()), outcome.status(),
                    backoffSeconds(job.attempts()), outcome.status(), job.id(), leaseOwner);
            jdbc.update("""
                    insert into manager_sync_attempts (id, outbox_id, attempt, outcome, http_status, error, duration_ms)
                    values (?, ?, ?, ?, ?, ?, ?)
                    """, UUID.randomUUID(), job.id(), job.attempts(), outcome.status(), outcome.httpStatus(),
                    truncate(outcome.error()), durationMs);
            if (updated == 0) log.warn("event=manager_sync_lease_lost id={}", job.id());
        });
        log.info("event=manager_sync_attempt id={} key={} attempt={} outcome={} http_status={} duration_ms={}",
                job.id(), job.key(), job.attempts(), outcome.status(), outcome.httpStatus(), durationMs);
    }

    private Outcome send(Job job) {
        final SalesInvoiceMapper.Result mapped;
        try {
            var order = json.readValue(job.payload(), OrderConfirmed.class);
            mapped = SalesInvoiceMapper.map(order, properties.retailCustomerKey(), itemKeys(order));
        } catch (RuntimeException exception) {
            return new Outcome("DEAD_LETTER", null, "Invalid outbox payload: " + exception.getClass().getSimpleName());
        }
        if (mapped instanceof SalesInvoiceMapper.Result.MissingMappings(var skus)) {
            return new Outcome("DEAD_LETTER", null, "Missing Manager item mapping for SKU(s): " + String.join(", ", skus));
        }
        var form = ((SalesInvoiceMapper.Result.Form) mapped).body();
        try {
            var response = client.putSalesInvoice(job.key(), form);
            return new Outcome("SUCCEEDED", response.getStatusCode().value(), null);
        } catch (RestClientResponseException exception) {
            int status = exception.getStatusCode().value();
            var body = exception.getResponseBodyAsString();
            if (status == 408 || status == 429 || status >= 500) return retryOrDeadLetter(job, status, "HTTP " + status);
            if (status == 404) {
                return new Outcome("DEAD_LETTER", status,
                        "Manager rejected PUT to a new key (404); creating at a client key may not be supported");
            }
            return new Outcome("DEAD_LETTER", status, "HTTP " + status + ": " + body);
        } catch (ResourceAccessException exception) {
            return retryOrDeadLetter(job, null, "I/O error: " + exception.getMostSpecificCause().getClass().getSimpleName());
        } catch (RestClientException exception) {
            return retryOrDeadLetter(job, null, "Client error: " + exception.getClass().getSimpleName());
        }
    }

    private Map<UUID, UUID> itemKeys(OrderConfirmed order) {
        var ids = order.lines().stream().map(OrderConfirmed.Line::productId).distinct().toList();
        var keys = new java.util.HashMap<UUID, UUID>();
        new NamedParameterJdbcTemplate(jdbc).query(
                "select product_id, manager_item_key from manager_item_mappings where product_id in (:ids)",
                new MapSqlParameterSource("ids", ids),
                (org.springframework.jdbc.core.RowCallbackHandler) rs ->
                        keys.put(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)));
        return keys;
    }

    private static Outcome retryOrDeadLetter(Job job, Integer status, String error) {
        return job.attempts() >= MAX_ATTEMPTS
                ? new Outcome("DEAD_LETTER", status, error + " (retries exhausted)")
                : new Outcome("RETRY", status, error);
    }

    /** Exponential backoff: 30 s doubling per attempt, capped at one hour, with +/-20% jitter. */
    static long backoffSeconds(int attempt) {
        long base = Math.min(3600L, 30L << Math.min(Math.max(attempt - 1, 0), 7));
        return Math.max(1L, Math.round(base * ThreadLocalRandom.current().nextDouble(0.8, 1.2)));
    }

    private static String truncate(String text) {
        return text == null ? null : text.length() > 1000 ? text.substring(0, 1000) : text;
    }
}
