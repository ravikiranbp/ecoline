package com.store.cart;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class CustomerCartCleanup {
    private final JdbcTemplate jdbc;

    CustomerCartCleanup(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Scheduled(fixedDelay = 3600000, initialDelay = 3600000)
    void cleanup() {
        jdbc.update("""
                with stale as (
                    select id from carts where customer_id is not null and status = 'ACTIVE'
                        and updated_at <= now() - interval '60 days'
                    order by updated_at, id for update skip locked limit 100
                ), removed as (
                    delete from cart_items using stale where cart_items.cart_id = stale.id returning cart_items.cart_id
                )
                update carts set status = 'ABANDONED', updated_at = now()
                from stale where carts.id = stale.id
                """);
    }
}
