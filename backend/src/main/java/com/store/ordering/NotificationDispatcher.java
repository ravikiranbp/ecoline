package com.store.ordering;

import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.UUID;

import com.store.whatsapp.NotificationProvider;
import com.store.whatsapp.NotificationProvider.OutboundMessage;
import com.store.whatsapp.NotificationProvider.Recipient;
import com.store.whatsapp.NotificationProvider.SendResult;
import com.store.whatsapp.NotificationProvider.Template;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Delivers notification_outbox rows on a scheduler thread. Rows are claimed with a lease, sent outside any
 * transaction, then finalised only if the lease is still held. Expired leases become UNCERTAIN, never retried.
 */
@Component
class NotificationDispatcher {
    private static final Logger log = LoggerFactory.getLogger(NotificationDispatcher.class);
    private static final int BATCH = 10;
    private static final int MAX_ATTEMPTS = 5;
    private record Job(UUID id, String recipientKind, String customerPhone, String eventType,
                       String payload, String deduplicationKey, int attempts) {}

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final NotificationProvider provider;
    private final JsonMapper json;
    private final String leaseOwner = ManagementFactory.getRuntimeMXBean().getName() + ":" + UUID.randomUUID();

    NotificationDispatcher(JdbcTemplate jdbc, TransactionTemplate transactions, NotificationProvider provider,
                           JsonMapper json) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.provider = provider;
        this.json = json;
    }

    @Scheduled(fixedDelay = 10000, initialDelay = 15000)
    void dispatch() {
        dispatchWith(provider);
    }

    void dispatchWith(NotificationProvider provider) {
        if (!provider.enabled()) return;
        int expired = jdbc.update("""
                update notification_outbox set sync_status = 'UNCERTAIN', lease_owner = null, lease_until = null,
                    last_error = 'Worker lease expired; delivery outcome unknown', updated_at = now()
                where sync_status = 'IN_PROGRESS' and lease_until < now()
                """);
        if (expired > 0) log.warn("event=notification_lease_expired count={}", expired);
        for (var job : claim()) deliver(job, provider);
    }

    private List<Job> claim() {
        return transactions.execute(status -> jdbc.query("""
                with due as (
                    select n.id from notification_outbox n join orders o on o.id = n.order_id
                    where n.sync_status in ('PENDING', 'RETRY')
                        and (n.next_retry_at is null or n.next_retry_at <= now())
                        and o.order_status <> 'CANCELLED'
                    order by n.created_at, n.id
                    for update of n skip locked limit ?
                )
                update notification_outbox n set sync_status = 'IN_PROGRESS', attempts = n.attempts + 1,
                    lease_owner = ?, lease_until = now() + interval '2 minutes', updated_at = now()
                from due where n.id = due.id
                returning n.id, n.recipient_kind, n.customer_phone, n.event_type, n.payload::text,
                    n.deduplication_key, n.attempts
                """, (rs, row) -> new Job(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                rs.getString(4), rs.getString(5), rs.getString(6), rs.getInt(7)), BATCH, leaseOwner));
    }

    private void deliver(Job job, NotificationProvider provider) {
        SendResult result;
        try {
            result = provider.send(message(job));
        } catch (RuntimeException exception) {
            result = new SendResult.Uncertain("Unexpected error: " + exception.getClass().getSimpleName());
        }
        int updated = switch (result) {
            case SendResult.Accepted accepted -> finish(job, "DELIVERED", null, accepted.providerMessageId(), null);
            case SendResult.Uncertain uncertain -> finish(job, "UNCERTAIN", uncertain.reason(), null, null);
            case SendResult.Rejected rejected when rejected.retryable() && job.attempts() < MAX_ATTEMPTS ->
                    finish(job, "RETRY", rejected.reason(), null, backoffSeconds(job.attempts()));
            case SendResult.Rejected rejected -> finish(job, "DEAD_LETTER", rejected.reason(), null, null);
        };
        var outcome = result.getClass().getSimpleName();
        if (updated == 0) log.warn("event=notification_lease_lost id={} outcome={}", job.id(), outcome);
        else log.info("event=notification_dispatched id={} attempt={} outcome={}", job.id(), job.attempts(), outcome);
    }

    private OutboundMessage message(Job job) {
        if (!"ORDER_CREATED".equals(job.eventType())) {
            throw new IllegalStateException("Unsupported notification event " + job.eventType());
        }
        var payload = json.readTree(job.payload());
        var orderNumber = payload.path("orderNumber").asString();
        var total = "KWD " + payload.path("total").asString();
        return "CUSTOMER".equals(job.recipientKind())
                ? new OutboundMessage(job.deduplicationKey(), new Recipient.Phone(job.customerPhone()),
                        Template.ORDER_CREATED_CUSTOMER, List.of(orderNumber, total))
                : new OutboundMessage(job.deduplicationKey(), new Recipient.Staff(),
                        Template.ORDER_CREATED_STAFF, List.of(orderNumber, payload.path("customerName").asString(), total));
    }

    private int finish(Job job, String status, String error, String providerMessageId, Long retryInSeconds) {
        return jdbc.update("""
                update notification_outbox set sync_status = ?, last_error = ?, provider_message_id = ?,
                    next_retry_at = case when ?::bigint is null then null else now() + (?::bigint * interval '1 second') end,
                    lease_owner = null, lease_until = null, updated_at = now()
                where id = ? and sync_status = 'IN_PROGRESS' and lease_owner = ?
                """, status, error == null ? null : error.length() > 1000 ? error.substring(0, 1000) : error,
                providerMessageId, retryInSeconds, retryInSeconds, job.id(), leaseOwner);
    }

    private static long backoffSeconds(int attempts) {
        return switch (attempts) {
            case 1 -> 60;
            case 2 -> 300;
            case 3 -> 900;
            default -> 3600;
        };
    }
}
