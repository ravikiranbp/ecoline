package com.store.catalog;

import java.math.BigDecimal;
import java.sql.Connection;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Listing signals pushed by other modules (reviews: rating; ordering: 30-day sales). The catalog stores them in
 * {@code product_metrics} for filtering, sorting and badges without depending on those modules. Writes happen only
 * when values change, because every write invalidates the catalog cache.
 */
@Service
public class ProductMetrics {
    private static final Logger log = LoggerFactory.getLogger(ProductMetrics.class);
    private final JdbcTemplate jdbc;
    private final DiscoveryProperties properties;

    public ProductMetrics(JdbcTemplate jdbc, DiscoveryProperties properties) {
        this.jdbc = jdbc;
        this.properties = properties;
    }

    /** Average of approved reviews (one decimal), or null with count 0 when none remain. */
    @Transactional
    public void recordRating(UUID productId, BigDecimal average, long count) {
        var rounded = count == 0 || average == null ? null : average.setScale(1, java.math.RoundingMode.HALF_UP);
        var changed = jdbc.queryForObject("""
                select not exists (select 1 from product_metrics where product_id = ?
                    and rating_count = ? and rating_average is not distinct from ?::numeric)
                """, Boolean.class, productId, count, rounded);
        if (!Boolean.TRUE.equals(changed)) return;
        jdbc.update("""
                insert into product_metrics (product_id, rating_average, rating_count) values (?, ?, ?)
                on conflict (product_id) do update set rating_average = excluded.rating_average,
                    rating_count = excluded.rating_count, updated_at = now()
                """, productId, rounded, count);
        log.info("event=product_rating_updated product_id={} average={} count={}", productId, rounded, count);
    }

    /**
     * Replaces 30-day sales counts (distinct confirmed orders per product; missing products mean zero) and recomputes
     * best-seller flags: the top N products per category with at least the configured number of orders.
     */
    @Transactional
    public void replacePopularity(Map<UUID, Integer> soldLast30Days) {
        var ids = soldLast30Days.keySet().toArray(UUID[]::new);
        var counts = soldLast30Days.values().toArray(Integer[]::new);
        var changes = jdbc.execute((ConnectionCallback<java.util.List<Object[]>>) connection -> jdbc.query("""
                with incoming as (select * from unnest(?::uuid[], ?::int[]) as t(product_id, sold)),
                desired as (
                    select p.id as product_id, coalesce(i.sold, 0) as sold,
                           coalesce(i.sold, 0) >= ? and rank() over (
                               partition by p.category_id order by coalesce(i.sold, 0) desc) <= ? as best
                    from products p left join incoming i on i.product_id = p.id
                )
                select d.product_id, d.sold, d.best from desired d left join product_metrics m on m.product_id = d.product_id
                where coalesce(m.sold_30d, 0) <> d.sold or coalesce(m.best_seller, false) <> d.best
                """, (rs, row) -> new Object[] { rs.getObject(1, UUID.class), rs.getInt(2), rs.getBoolean(3) },
                array(connection, "uuid", ids), array(connection, "int4", counts),
                properties.bestSellerMinOrders(), properties.bestSellerPerCategory()));
        if (changes == null || changes.isEmpty()) return;
        jdbc.batchUpdate("""
                insert into product_metrics (product_id, sold_30d, best_seller) values (?, ?, ?)
                on conflict (product_id) do update set sold_30d = excluded.sold_30d,
                    best_seller = excluded.best_seller, updated_at = now()
                """, changes);
        log.info("event=product_popularity_updated changed_products={}", changes.size());
    }

    private static java.sql.Array array(Connection connection, String type, Object[] values) {
        try {
            return connection.createArrayOf(type, values);
        } catch (java.sql.SQLException exception) {
            throw new IllegalStateException("Could not create SQL array", exception);
        }
    }
}
