package com.store.ordering;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Published once when an order becomes ORDER_CONFIRMED (stock deducted). Persisted in the Spring Modulith event
 * publication registry in the same transaction as the confirmation, so listeners receive it at least once.
 */
public record OrderConfirmed(UUID orderId, String orderNumber, Instant confirmedAt, BigDecimal total,
                             List<Line> lines) {
    public record Line(UUID productId, String sku, String name, long quantity, BigDecimal unitPrice,
                       BigDecimal lineTotal) {}

    public OrderConfirmed {
        lines = List.copyOf(lines);
    }
}
