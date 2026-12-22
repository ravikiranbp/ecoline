package com.store.inventory;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** @param lowStockThreshold store-wide "low stock" level in sellable units, used when a product has no own level. */
@ConfigurationProperties(prefix = "store.inventory")
record InventoryProperties(int lowStockThreshold) {
    InventoryProperties {
        if (lowStockThreshold < 0 || lowStockThreshold > 1_000_000) {
            throw new IllegalArgumentException("INVENTORY_LOW_STOCK_THRESHOLD must be between 0 and 1000000");
        }
    }
}
