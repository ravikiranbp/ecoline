package com.store.catalog;

import java.time.OffsetDateTime;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Scheduled discounts start and end without a database write, so this bumps the catalog cache revision once a
 * start or end time has passed. Cached listings and ETags then show the new price within about a minute.
 */
@Component
class DiscountScheduleTicker {
    private static final Logger log = LoggerFactory.getLogger(DiscountScheduleTicker.class);
    private final JdbcTemplate jdbc;
    private OffsetDateTime lastTick;

    DiscountScheduleTicker(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Scheduled(fixedDelayString = "PT1M", initialDelayString = "PT1M")
    synchronized void tick() {
        var now = jdbc.queryForObject("select now()", OffsetDateTime.class);
        if (lastTick != null) {
            var bumped = jdbc.update("""
                    update catalog_cache_revision set revision = revision + 1
                    where singleton and exists (
                        select 1 from price_discounts
                        where active and ((starts_at > ? and starts_at <= ?) or (ends_at > ? and ends_at <= ?)))
                    """, lastTick, now, lastTick, now);
            if (bumped > 0) log.info("Discount schedule boundary passed; catalog cache refreshed");
        }
        lastTick = now;
    }
}
