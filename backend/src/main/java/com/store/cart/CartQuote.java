package com.store.cart;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

public final class CartQuote {
    public record Item(UUID productId, String sku, String name, long quantity, String unitPrice) {}

    private CartQuote() {}

    public static String fingerprint(List<Item> items) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            for (var item : items.stream().sorted(Comparator.comparing(Item::productId)).toList()) {
                for (var value : List.of(item.productId().toString(), item.sku(), item.name(),
                        Long.toString(item.quantity()), item.unitPrice())) {
                    var bytes = value.getBytes(StandardCharsets.UTF_8);
                    digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
                    digest.update(bytes);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
