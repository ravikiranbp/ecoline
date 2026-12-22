package com.store.ordering;

import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read-only purchase facts for other modules (verified-purchase reviews, recommendations). */
@Service
public class PurchaseHistory {
    private final JdbcTemplate jdbc;

    public PurchaseHistory(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** True when the customer has a confirmed (paid) order containing the product. */
    @Transactional(readOnly = true)
    public boolean hasConfirmedPurchase(UUID customerId, UUID productId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from orders o join order_items i on i.order_id = o.id
                               where o.customer_id = ? and i.product_id = ? and o.order_status = 'ORDER_CONFIRMED')
                """, Boolean.class, customerId, productId));
    }

    /** Products most often in the same confirmed orders as the given product, most frequent first. */
    @Transactional(readOnly = true)
    public List<UUID> boughtTogether(UUID productId, int limit) {
        return jdbc.queryForList("""
                select other.product_id from order_items mine
                join orders o on o.id = mine.order_id and o.order_status = 'ORDER_CONFIRMED'
                join order_items other on other.order_id = o.id and other.product_id <> mine.product_id
                where mine.product_id = ?
                group by other.product_id
                order by count(distinct o.id) desc, other.product_id
                limit ?
                """, UUID.class, productId, limit);
    }
}
