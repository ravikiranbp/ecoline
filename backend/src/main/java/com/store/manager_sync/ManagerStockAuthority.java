package com.store.manager_sync;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.store.inventory.StockAuthority;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

/** In stock-master mode, products mapped to a Manager.io inventory item get their stock only from Manager.io. */
@Component
class ManagerStockAuthority implements StockAuthority {
    private final ManagerProperties properties;
    private final NamedParameterJdbcTemplate jdbc;

    ManagerStockAuthority(ManagerProperties properties, JdbcTemplate jdbc) {
        this.properties = properties;
        this.jdbc = new NamedParameterJdbcTemplate(jdbc);
    }

    @Override
    public String systemName() {
        return "Manager.io";
    }

    @Override
    public Set<UUID> managedProducts(Collection<UUID> productIds) {
        if (!properties.stockMaster() || productIds.isEmpty()) return Set.of();
        return new HashSet<>(jdbc.queryForList("select product_id from manager_item_mappings where product_id in (:ids)",
                new MapSqlParameterSource("ids", List.copyOf(productIds)), UUID.class));
    }
}
