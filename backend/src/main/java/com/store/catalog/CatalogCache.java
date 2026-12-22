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
@org.springframework.boot.context.properties.EnableConfigurationProperties(DiscoveryProperties.class)
class CatalogCacheConfiguration {
    @Bean
    CacheManager cacheManager() {
        var manager = new CaffeineCacheManager("catalog-categories", "catalog-products", "catalog-product",
                "catalog-facets", "catalog-suggestions");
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

    ProductController.ProductPage products(ProductSearch.Query query) {
        return queries.products(revision(), query);
    }

    ProductSearch.Facets facets(ProductController.Channel channel, UUID categoryId, String search) {
        return queries.facets(revision(), channel, categoryId, search);
    }

    List<String> suggestions(ProductController.Channel channel, String q) {
        return queries.suggestions(revision(), channel, q.toLowerCase(java.util.Locale.ROOT));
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
    private final ProductSearch search;

    CachedCatalogQueries(CategoryService categories, ProductService products, ProductSearch search) {
        this.categories = categories;
        this.products = products;
        this.search = search;
    }

    @Cacheable(cacheNames = "catalog-categories", sync = true)
    public List<CategoryController.Category> categories(long revision) {
        return categories.publicCategories();
    }

    @Cacheable(cacheNames = "catalog-products", sync = true)
    public ProductController.ProductPage products(long revision, ProductSearch.Query query) {
        return search.search(query);
    }

    @Cacheable(cacheNames = "catalog-facets", sync = true)
    public ProductSearch.Facets facets(long revision, ProductController.Channel channel, UUID categoryId, String text) {
        return search.facets(channel, categoryId, text);
    }

    @Cacheable(cacheNames = "catalog-suggestions", sync = true)
    public List<String> suggestions(long revision, ProductController.Channel channel, String q) {
        return search.suggestions(channel, q);
    }

    @Cacheable(cacheNames = "catalog-product", sync = true)
    public ProductController.ProductView product(long revision, UUID id, ProductController.Channel channel) {
        return products.publicProduct(id, channel);
    }
}
