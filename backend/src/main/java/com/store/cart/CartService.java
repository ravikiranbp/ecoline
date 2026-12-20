package com.store.cart;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.store.catalog.RetailCatalog;
import com.store.inventory.InventoryService;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class CartService {
    private final SecureRandom random = new SecureRandom();
    private final JdbcTemplate jdbc;
    private final RetailCatalog catalog;
    private final InventoryService inventory;

    CartService(JdbcTemplate jdbc, RetailCatalog catalog, InventoryService inventory) {
        this.jdbc = jdbc;
        this.catalog = catalog;
        this.inventory = inventory;
    }

    record Created(UUID id, String token, String mergeWarning, boolean created) {}
    record Item(UUID productId, String sku, String name, long quantity, String unitPrice,
                String lineTotal, long available, boolean purchasable) {}
    record Cart(UUID id, java.util.List<Item> items, String total, String quote, String mergeWarning) {}
    private record Row(UUID productId, long quantity) {}
    private record Resolved(UUID id, String warning, boolean created) {}
    private static final String MERGE_WARNING = "Your guest cart could not be merged because of stock or cart limits. "
            + "Your account cart is unchanged; sign out to review the guest cart.";

    @Transactional
    Created create(String token, UUID customerId) {
        if (customerId != null) {
            var resolved = resolveCustomer(customerId, token);
            return new Created(resolved.id(), null, resolved.warning(), resolved.created());
        }
        var existing = lookupGuest(token, false);
        if (existing.isPresent()) return new Created(existing.get(), null, null, false);
        var tokenBytes = new byte[32];
        random.nextBytes(tokenBytes);
        var newToken = Base64.getUrlEncoder().withoutPadding().encodeToString(tokenBytes);
        var id = UUID.randomUUID();
        jdbc.update("insert into carts (id, guest_token_hash) values (?, ?)", id, hash(newToken));
        return new Created(id, newToken, null, true);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Cart current(String token, UUID customerId) {
        return view(find(token, customerId, false), null);
    }

    @Transactional
    Cart setQuantity(UUID cartId, UUID productId, long quantity, String token, UUID customerId) {
        if (quantity < 1 || quantity > 1_000_000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Quantity must be between 1 and 1000000");
        }
        var id = find(token, customerId, true);
        if (!id.equals(cartId)) throw notFound();
        catalog.product(productId, quantity);
        if (inventory.available(productId) < quantity) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Requested quantity is not available");
        }
        var count = jdbc.queryForObject("select count(*) from cart_items where cart_id = ?", Integer.class, id);
        var exists = jdbc.queryForObject("select exists(select 1 from cart_items where cart_id = ? and product_id = ?)",
                Boolean.class, id, productId);
        if (count != null && count >= 50 && !Boolean.TRUE.equals(exists)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Cart cannot contain more than 50 products");
        }
        jdbc.update("""
                insert into cart_items (cart_id, product_id, quantity) values (?, ?, ?)
                on conflict (cart_id, product_id) do update set quantity = excluded.quantity, updated_at = now()
                """, id, productId, quantity);
        jdbc.update("update carts set updated_at = now() where id = ?", id);
        return view(id, null);
    }

    @Transactional
    Cart add(UUID cartId, UUID productId, long increment, String token, UUID customerId) {
        var id = find(token, customerId, true);
        if (!id.equals(cartId)) throw notFound();
        var existing = jdbc.query("select quantity from cart_items where cart_id = ? and product_id = ?",
                (rs, row) -> rs.getLong(1), id, productId).stream().findFirst().orElse(0L);
        if (increment < 1 || increment > 1_000_000 - existing) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cart quantity exceeds the limit");
        }
        return setQuantity(id, productId, existing + increment, token, customerId);
    }

    @Transactional
    Cart remove(UUID cartId, UUID productId, String token, UUID customerId) {
        var id = find(token, customerId, true);
        if (!id.equals(cartId)) throw notFound();
        if (jdbc.update("delete from cart_items where cart_id = ? and product_id = ?", id, productId) == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Cart item not found");
        }
        jdbc.update("update carts set updated_at = now() where id = ?", id);
        return view(id, null);
    }

    private UUID find(String token, UUID customerId, boolean lock) {
        if (customerId == null) return lookupGuest(token, lock).orElseThrow(CartService::notFound);
        return jdbc.query("""
                select id from carts where customer_id = ? and status = 'ACTIVE'
                    and updated_at > now() - interval '60 days'
                """ + (lock ? " for update" : ""),
                (rs, row) -> rs.getObject(1, UUID.class), customerId).stream().findFirst()
                .orElseThrow(CartService::notFound);
    }

    private Optional<UUID> lookupGuest(String token, boolean lock) {
        if (token == null || !token.matches("[A-Za-z0-9_-]{43}")) return Optional.empty();
        return jdbc.query("select id from carts where customer_id is null and guest_token_hash = ? and status = 'ACTIVE'"
                        + (lock ? " for update" : ""),
                (rs, row) -> rs.getObject(1, UUID.class), hash(token)).stream().findFirst();
    }

    private Resolved resolveCustomer(UUID customerId, String guestToken) {
        jdbc.queryForObject("select id from customer_accounts where id = ? for update", UUID.class, customerId);
        var stale = jdbc.query("""
                select id from carts where customer_id = ? and status = 'ACTIVE'
                    and updated_at <= now() - interval '60 days' for update
                """, (rs, row) -> rs.getObject(1, UUID.class), customerId);
        for (var id : stale) {
            jdbc.update("delete from cart_items where cart_id = ?", id);
            jdbc.update("update carts set status = 'ABANDONED', updated_at = now() where id = ?", id);
        }
        var existing = jdbc.query("select id from carts where customer_id = ? and status = 'ACTIVE' for update",
                (rs, row) -> rs.getObject(1, UUID.class), customerId);
        var id = existing.isEmpty() ? UUID.randomUUID() : existing.getFirst();
        if (existing.isEmpty()) jdbc.update("insert into carts (id, customer_id) values (?, ?)", id, customerId);
        var guest = lookupGuest(guestToken, true);
        if (guest.isPresent() && !merge(id, guest.get())) return new Resolved(id, MERGE_WARNING, existing.isEmpty());
        return new Resolved(id, null, existing.isEmpty());
    }

    private boolean merge(UUID accountCart, UUID guestCart) {
        var guestRows = rows(guestCart);
        if (guestRows.isEmpty()) {
            jdbc.update("update carts set status = 'ABANDONED', updated_at = now() where id = ?", guestCart);
            return true;
        }
        var combined = new LinkedHashMap<UUID, Long>();
        for (var row : rows(accountCart)) combined.put(row.productId(), row.quantity());
        for (var row : guestRows) {
            var quantity = combined.getOrDefault(row.productId(), 0L) + row.quantity();
            if (quantity > 1_000_000) return false;
            combined.put(row.productId(), quantity);
        }
        if (combined.size() > 50) return false;
        for (var item : combined.entrySet()) {
            if (catalog.availableProduct(item.getKey(), item.getValue()).isEmpty()
                    || inventory.available(item.getKey()) < item.getValue()) return false;
        }
        for (var item : combined.entrySet()) {
            jdbc.update("""
                    insert into cart_items (cart_id, product_id, quantity) values (?, ?, ?)
                    on conflict (cart_id, product_id) do update set quantity = excluded.quantity, updated_at = now()
                    """, accountCart, item.getKey(), item.getValue());
        }
        if (!combined.isEmpty()) jdbc.update("update carts set updated_at = now() where id = ?", accountCart);
        jdbc.update("delete from cart_items where cart_id = ?", guestCart);
        jdbc.update("update carts set status = 'ABANDONED', updated_at = now() where id = ?", guestCart);
        return true;
    }

    private List<Row> rows(UUID id) {
        return jdbc.query("select product_id, quantity from cart_items where cart_id = ? order by product_id",
                (rs, row) -> new Row(rs.getObject(1, UUID.class), rs.getLong(2)), id);
    }

    private Cart view(UUID id, String warning) {
        var rows = rows(id);
        var items = new java.util.ArrayList<Item>();
        var total = BigDecimal.ZERO.setScale(3);
        var allPriced = true;
        for (var row : rows) {
            var productId = row.productId();
            var quantity = row.quantity();
            var found = catalog.availableProduct(productId, quantity);
            if (found.isEmpty()) {
                items.add(new Item(productId, "", "Unavailable product", quantity, null, null, 0, false));
                allPriced = false;
                continue;
            }
            var product = found.get();
            var available = inventory.available(productId);
            var line = new BigDecimal(product.unitPrice()).multiply(BigDecimal.valueOf(quantity));
            total = total.add(line);
            items.add(new Item(productId, product.sku(), product.name(), quantity, product.unitPrice(),
                    line.toPlainString(), available, available >= quantity));
        }
        var quote = allPriced ? CartQuote.fingerprint(items.stream()
                .map(item -> new CartQuote.Item(item.productId(), item.sku(), item.name(),
                        item.quantity(), item.unitPrice())).toList()) : null;
        return new Cart(id, java.util.List.copyOf(items), allPriced ? total.toPlainString() : null, quote, warning);
    }

    static byte[] hash(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Cart not found");
    }
}
