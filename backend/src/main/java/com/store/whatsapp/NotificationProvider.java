package com.store.whatsapp;

import java.util.List;

/**
 * Sends a WhatsApp template message. Implementations must not throw: every outcome is reported as a
 * {@link SendResult}. Callers must invoke this outside HTTP request threads and record the result in an outbox.
 */
public interface NotificationProvider {
    boolean enabled();

    SendResult send(OutboundMessage message);

    enum Template { ORDER_CREATED_CUSTOMER, ORDER_CREATED_STAFF }

    sealed interface Recipient {
        record Phone(String raw) implements Recipient {}
        record Staff() implements Recipient {}
    }

    record OutboundMessage(String idempotencyKey, Recipient recipient, Template template, List<String> bodyParameters) {
        public OutboundMessage {
            bodyParameters = List.copyOf(bodyParameters);
        }
    }

    sealed interface SendResult {
        /** Accepted by the provider. This is not proof of delivery to the handset. */
        record Accepted(String providerMessageId) implements SendResult {}
        /** Definitely not sent. Retryable only when the provider rejected the request before processing it. */
        record Rejected(String reason, boolean retryable) implements SendResult {}
        /** The request may or may not have been sent; must not be retried automatically. */
        record Uncertain(String reason) implements SendResult {}
    }
}
