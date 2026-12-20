package com.store.catalog;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Development-only sample catalog. Enabled by SAMPLE_DATA_ENABLED=true; idempotent by slug and SKU.
 * Stock is left at zero: adjust it through the audited inventory screen.
 */
@Component
@ConditionalOnProperty(name = "store.sample-data.enabled", havingValue = "true")
class SampleCatalogSeeder implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(SampleCatalogSeeder.class);

    private record Category(String slug, String name, int sortOrder) {}
    private record Item(String category, String sku, String name, String description, String specifications,
                        String channel, String retail, String retailBulk, String corporate) {}

    private static final List<Category> CATEGORIES = List.of(
            new Category("laptops", "Laptops", 1),
            new Category("smartphones", "Smartphones", 2),
            new Category("monitors", "Monitors", 3),
            new Category("audio", "Audio", 4),
            new Category("networking", "Networking", 5),
            new Category("accessories", "Accessories", 6));

    private static final List<Item> ITEMS = List.of(
            new Item("laptops", "SAMPLE-LAP-14", "14-inch Business Laptop",
                    "Lightweight laptop for office work.", "14\" FHD, 16 GB RAM, 512 GB SSD", "BOTH",
                    "289.000", "279.500", "265.000"),
            new Item("laptops", "SAMPLE-LAP-16", "16-inch Performance Laptop",
                    "Laptop for design and development workloads.", "16\" QHD, 32 GB RAM, 1 TB SSD", "BOTH",
                    "549.000", null, "515.000"),
            new Item("laptops", "SAMPLE-LAP-13S", "13-inch Student Laptop",
                    "Compact laptop for study.", "13.3\" FHD, 8 GB RAM, 256 GB SSD", "RETAIL",
                    "169.900", null, null),
            new Item("laptops", "SAMPLE-LAP-WS", "Mobile Workstation",
                    "Workstation for engineering teams.", "16\" 4K, 64 GB RAM, 2 TB SSD", "CORPORATE",
                    null, null, "1180.000"),
            new Item("smartphones", "SAMPLE-PHN-65", "6.5-inch Smartphone 128 GB",
                    "Everyday smartphone.", "6.5\" OLED, 128 GB, dual SIM", "BOTH",
                    "119.000", null, "109.000"),
            new Item("smartphones", "SAMPLE-PHN-67P", "6.7-inch Smartphone Pro 256 GB",
                    "Flagship-class smartphone.", "6.7\" OLED 120 Hz, 256 GB, triple camera", "BOTH",
                    "329.000", null, "305.000"),
            new Item("smartphones", "SAMPLE-PHN-RUG", "Rugged Field Smartphone",
                    "Drop- and water-resistant phone for field staff.", "6.1\", IP68, 128 GB", "CORPORATE",
                    null, null, "142.000"),
            new Item("monitors", "SAMPLE-MON-24", "24-inch FHD Monitor",
                    "Office monitor.", "23.8\" IPS, 1920x1080, 75 Hz", "BOTH",
                    "45.500", "43.000", "41.250"),
            new Item("monitors", "SAMPLE-MON-27Q", "27-inch QHD Monitor",
                    "Sharp monitor for productivity.", "27\" IPS, 2560x1440, USB-C", "BOTH",
                    "89.000", null, "82.000"),
            new Item("monitors", "SAMPLE-MON-34W", "34-inch Ultrawide Monitor",
                    "Curved ultrawide display.", "34\" VA, 3440x1440, 144 Hz", "RETAIL",
                    "149.750", null, null),
            new Item("audio", "SAMPLE-AUD-ANC", "Wireless Noise-Cancelling Headphones",
                    "Over-ear headphones with active noise cancellation.", "Bluetooth 5.3, 30 h battery", "BOTH",
                    "59.900", null, "54.000"),
            new Item("audio", "SAMPLE-AUD-EAR", "True Wireless Earbuds",
                    "Compact earbuds with charging case.", "Bluetooth 5.3, IPX4", "RETAIL",
                    "24.500", null, null),
            new Item("audio", "SAMPLE-AUD-SPK", "Conference Speakerphone",
                    "USB/Bluetooth speakerphone for meeting rooms.", "360° microphones, USB-C", "BOTH",
                    "39.000", null, "35.500"),
            new Item("networking", "SAMPLE-NET-AX3", "Wi-Fi 6 Router",
                    "Dual-band home and small-office router.", "AX3000, 4x gigabit LAN", "BOTH",
                    "29.900", null, "27.000"),
            new Item("networking", "SAMPLE-NET-MESH", "Wi-Fi 6 Mesh Kit (3-pack)",
                    "Whole-home mesh coverage.", "AX1800, 3 nodes", "RETAIL",
                    "64.000", null, null),
            new Item("networking", "SAMPLE-NET-SW24", "24-Port Managed Switch",
                    "Managed gigabit switch for offices.", "24x GbE, 4x SFP, VLAN", "CORPORATE",
                    null, null, "118.000"),
            new Item("accessories", "SAMPLE-ACC-DOCK", "USB-C Docking Station",
                    "Single-cable desk dock.", "2x HDMI, 3x USB-A, 100 W PD", "BOTH",
                    "34.750", "32.500", "30.000"),
            new Item("accessories", "SAMPLE-ACC-KBM", "Wireless Keyboard and Mouse Set",
                    "Quiet wireless desktop set.", "2.4 GHz, Arabic/English layout", "BOTH",
                    "12.900", "11.500", "10.250"),
            new Item("accessories", "SAMPLE-ACC-PB20", "20,000 mAh Power Bank",
                    "Portable charger with fast charging.", "65 W USB-C PD", "RETAIL",
                    "14.250", null, null),
            new Item("accessories", "SAMPLE-ACC-BAG", "15.6-inch Laptop Backpack",
                    "Padded backpack for laptops up to 15.6 inches.", "Water-resistant, 25 L", "BOTH",
                    "9.500", "8.750", "8.000"));

    private final JdbcTemplate jdbc;

    SampleCatalogSeeder(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        int categories = 0;
        int products = 0;
        for (var category : CATEGORIES) {
            categories += jdbc.update("""
                    insert into categories (id, slug, name, sort_order, active) values (?, ?, ?, ?, true)
                    on conflict (slug) do nothing
                    """, id("category:" + category.slug()), category.slug(), category.name(), category.sortOrder());
        }
        for (var item : ITEMS) {
            var categoryId = jdbc.queryForObject("select id from categories where slug = ?", UUID.class,
                    item.category());
            var productId = id("product:" + item.sku());
            int inserted = jdbc.update("""
                    insert into products (id, category_id, sku, name, description, specifications,
                                          active, storefront_channel)
                    values (?, ?, ?, ?, ?, ?, true, ?)
                    on conflict (sku) do nothing
                    """, productId, categoryId, item.sku(), item.name(), item.description(),
                    item.specifications(), item.channel());
            if (inserted == 0) continue;
            products++;
            price(productId, "RETAIL", 1, item.retail());
            price(productId, "RETAIL", 5, item.retailBulk());
            price(productId, "CORPORATE", 1, item.corporate());
        }
        log.info("event=sample_catalog_seeded categories_inserted={} products_inserted={}", categories, products);
    }

    private void price(UUID productId, String channel, int minQuantity, String amount) {
        if (amount == null) return;
        jdbc.update("insert into product_prices (product_id, channel, min_quantity, unit_price) values (?, ?, ?, ?)",
                productId, channel, minQuantity, new BigDecimal(amount).setScale(3));
    }

    private static UUID id(String key) {
        return UUID.nameUUIDFromBytes(("euroline-sample:" + key).getBytes(StandardCharsets.UTF_8));
    }
}
