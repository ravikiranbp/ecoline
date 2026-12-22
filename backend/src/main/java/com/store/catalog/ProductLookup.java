package com.store.catalog;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Minimal product facts for other modules (e.g. product names in the review moderation queue). */
@Service
public class ProductLookup {
    private final JdbcTemplate jdbc;

    public ProductLookup(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Map<UUID, String> names(Collection<UUID> ids) {
        var names = new HashMap<UUID, String>();
        if (ids.isEmpty()) return names;
        new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc).query(
                "select id, name from products where id in (:ids)",
                new org.springframework.jdbc.core.namedparam.MapSqlParameterSource("ids", List.copyOf(ids)),
                rs -> { names.put(rs.getObject(1, UUID.class), rs.getString(2)); });
        return names;
    }
}
