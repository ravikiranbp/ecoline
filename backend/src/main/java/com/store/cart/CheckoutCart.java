package com.store.cart;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class CheckoutCart {
    public record Item(UUID productId, long quantity) {}
    public record Snapshot(UUID id, String status, UUID customerId, List<Item> items) {}
    private final JdbcTemplate jdbc;

    public CheckoutCart(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Snapshot lock(UUID cartId, String token, UUID customerId) {
        var hash = token != null && token.matches("[A-Za-z0-9_-]{43}") ? CartService.hash(token) : null;
        if (hash == null && customerId == null) throw notFound();
        var carts = jdbc.query("""
                select status, customer_id from carts where id = ? and
                    ((customer_id is not null and customer_id = ?::uuid)
                     or (customer_id is null and guest_token_hash = ?))
                    and (customer_id is null or status <> 'ACTIVE' or updated_at > now() - interval '60 days')
                for update
                """, (rs, row) -> new Snapshot(cartId, rs.getString(1), rs.getObject(2, UUID.class), List.of()),
                cartId, customerId, hash);
        if (carts.isEmpty()) throw notFound();
        var items = jdbc.query("select product_id, quantity from cart_items where cart_id = ? order by product_id",
                (rs, row) -> new Item(rs.getObject(1, UUID.class), rs.getLong(2)), cartId);
        var cart = carts.getFirst();
        return new Snapshot(cartId, cart.status(), cart.customerId(), List.copyOf(items));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void complete(UUID cartId) {
        if (jdbc.update("update carts set status = 'CHECKED_OUT', updated_at = now() where id = ? and status = 'ACTIVE'",
                cartId) != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Cart has already been checked out");
        }
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Cart not found");
    }
}
