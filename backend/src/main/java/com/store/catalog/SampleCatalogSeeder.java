package com.store.catalog;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Development-only sample catalog from classpath:sample-data/catalog.json (original, unbranded demo content).
 * Enabled by SAMPLE_DATA_ENABLED=true; idempotent by category slug and SKU and never overwrites existing rows.
 * Stock is left at zero: adjust it through the audited inventory screen.
 */
@Component
@ConditionalOnProperty(name = "store.sample-data.enabled", havingValue = "true")
class SampleCatalogSeeder implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(SampleCatalogSeeder.class);

    record Category(String slug, String name, int sortOrder) {}
    record Item(String category, String sku, String name, String description, String specifications,
                String channel, String retail, String retailBulk, String corporate) {}
    record Catalog(List<Category> categories, List<Item> products) {}

    private final JdbcTemplate jdbc;
    private final JsonMapper json;

    SampleCatalogSeeder(JdbcTemplate jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) throws IOException {
        Catalog catalog;
        try (var input = new ClassPathResource("sample-data/catalog.json").getInputStream()) {
            catalog = json.readerFor(Catalog.class)
                    .without(tools.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .readValue(input);
        }
        int categories = 0;
        int products = 0;
        for (var category : catalog.categories()) {
            categories += jdbc.update("""
                    insert into categories (id, slug, name, sort_order, active) values (?, ?, ?, ?, true)
                    on conflict (slug) do nothing
                    """, id("category:" + category.slug()), category.slug(), category.name(), category.sortOrder());
        }
        for (var item : catalog.products()) {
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
            for (var attribute : ProductService.attributes(item.specifications()).entrySet()) {
                jdbc.update("insert into product_attributes (product_id, name, value) values (?, ?, ?)",
                        productId, attribute.getKey(), attribute.getValue());
            }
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
