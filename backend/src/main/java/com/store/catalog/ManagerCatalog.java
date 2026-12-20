package com.store.catalog;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ManagerCatalog {
    public record Product(UUID id, String sku, String name, boolean active) {}
    private final JdbcTemplate jdbc;

    public ManagerCatalog(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public List<Product> products(UUID after, int limit) {
        return jdbc.query("""
                select id, sku, name, active from products
                where (?::uuid is null or id > ?::uuid) order by id limit ?
                """, (rs, row) -> new Product(rs.getObject(1, UUID.class), rs.getString(2),
                rs.getString(3), rs.getBoolean(4)), after, after, limit);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Product lockProduct(UUID id) {
        return jdbc.query("select id, sku, name, active from products where id = ? for update",
                (rs, row) -> new Product(rs.getObject(1, UUID.class), rs.getString(2),
                        rs.getString(3), rs.getBoolean(4)), id).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found"));
    }
}
