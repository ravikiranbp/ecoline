package com.store.ordering;

import java.util.HashMap;
import java.util.UUID;

import com.store.catalog.ProductMetrics;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Pushes real 30-day sales (distinct confirmed orders per product) to the catalog for best-seller and
 * "bought in past month" badges and the best-selling sort. Idempotent, so running on several instances is safe.
 */
@Component
class PopularityRefresher {
    private final JdbcTemplate jdbc;
    private final ProductMetrics metrics;

    PopularityRefresher(JdbcTemplate jdbc, ProductMetrics metrics) {
        this.jdbc = jdbc;
        this.metrics = metrics;
    }

    @Scheduled(initialDelayString = "${store.catalog.popularity-initial-delay:PT30S}",
            fixedDelayString = "${store.catalog.popularity-refresh:PT15M}")
    @Transactional
    void refresh() {
        var sold = new HashMap<UUID, Integer>();
        jdbc.query("""
                select i.product_id, count(distinct o.id) from orders o join order_items i on i.order_id = o.id
                where o.order_status = 'ORDER_CONFIRMED' and o.confirmed_at >= now() - interval '30 days'
                group by i.product_id
                """, rs -> { sold.put(rs.getObject(1, UUID.class), rs.getInt(2)); });
        metrics.replacePopularity(sold);
    }
}
