package com.store.catalog;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Configuration
@EnableCaching
class CatalogCacheConfiguration {
    @Bean
    CacheManager cacheManager() {
        var manager = new CaffeineCacheManager("catalog-categories", "catalog-products", "catalog-product");
        manager.setCaffeine(Caffeine.newBuilder().maximumSize(1000).expireAfterWrite(Duration.ofMinutes(5)));
        manager.setAllowNullValues(false);
        return manager;
    }
}

@Component
class CatalogCache {
    private final JdbcTemplate jdbc;
    private final CachedCatalogQueries queries;

    CatalogCache(JdbcTemplate jdbc, CachedCatalogQueries queries) {
        this.jdbc = jdbc;
        this.queries = queries;
    }

    List<CategoryController.Category> categories() {
        return queries.categories(revision());
    }

    ProductController.ProductPage products(ProductController.Channel channel, UUID categoryId,
                                           String search, UUID after, int limit) {
        return queries.products(revision(), channel, categoryId, search, after, limit);
    }

    ProductController.ProductView product(UUID id, ProductController.Channel channel) {
        return queries.product(revision(), id, channel);
    }

    private long revision() {
        return jdbc.queryForObject("select revision from catalog_cache_revision where singleton", Long.class);
    }
}

@Component
class CachedCatalogQueries {
    private final CategoryService categories;
    private final ProductService products;

    CachedCatalogQueries(CategoryService categories, ProductService products) {
        this.categories = categories;
        this.products = products;
    }

    @Cacheable(cacheNames = "catalog-categories", sync = true)
    public List<CategoryController.Category> categories(long revision) {
        return categories.publicCategories();
    }

    @Cacheable(cacheNames = "catalog-products", sync = true)
    public ProductController.ProductPage products(long revision, ProductController.Channel channel,
                                                   UUID categoryId, String search, UUID after, int limit) {
        return products.list(channel, categoryId, search, after, limit, false);
    }

    @Cacheable(cacheNames = "catalog-product", sync = true)
    public ProductController.ProductView product(long revision, UUID id, ProductController.Channel channel) {
        return products.publicProduct(id, channel);
    }
}
