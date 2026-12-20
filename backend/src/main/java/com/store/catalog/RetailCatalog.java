package com.store.catalog;

import java.util.Comparator;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;

@Service
public class RetailCatalog {
    public record Product(UUID id, String sku, String name, String unitPrice) {}
    private final ProductService products;

    public RetailCatalog(ProductService products) {
        this.products = products;
    }

    public Product product(UUID id, long quantity) {
        return toProduct(products.publicProduct(id, ProductController.Channel.RETAIL), quantity);
    }

    private Product toProduct(ProductController.ProductView product, long quantity) {
        var price = product.prices().stream().filter(tier -> tier.minQuantity() <= quantity)
                .max(Comparator.comparingInt(ProductController.Price::minQuantity))
                .orElseThrow(() -> new IllegalStateException("Retail product has no applicable price"));
        return new Product(product.id(), product.sku(), product.name(), price.unitPrice());
    }

    public Optional<Product> availableProduct(UUID id, long quantity) {
        return products.availablePublicProduct(id, ProductController.Channel.RETAIL)
                .map(product -> toProduct(product, quantity));
    }
}
