package com.store.catalog;

import java.util.UUID;

import org.springframework.stereotype.Service;

@Service
public class CorporateCatalog {
    public record Product(UUID id, String sku, String name) {}
    private final ProductService products;

    public CorporateCatalog(ProductService products) {
        this.products = products;
    }

    public Product product(UUID id) {
        var product = products.publicProduct(id, ProductController.Channel.CORPORATE);
        return new Product(product.id(), product.sku(), product.name());
    }
}
