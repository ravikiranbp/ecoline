package com.store.catalog;

import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class ProductController {
    private final ProductService products;
    private final CatalogCache cache;

    ProductController(ProductService products, CatalogCache cache) {
        this.products = products;
        this.cache = cache;
    }

    @GetMapping("/api/products")
    ProductPage catalog(@RequestParam(defaultValue = "RETAIL") Channel channel,
                        @RequestParam(required = false) UUID categoryId,
                        @RequestParam(defaultValue = "") @Size(max = 100) String search,
                        @RequestParam(required = false) UUID after,
                        @RequestParam(defaultValue = "24") int limit) {
        return cache.products(channel, categoryId, search, after, checkedLimit(limit));
    }

    @GetMapping("/api/products/{id}")
    ProductView details(@PathVariable UUID id, @RequestParam(defaultValue = "RETAIL") Channel channel) {
        return cache.product(id, channel);
    }

    @GetMapping("/api/admin/products")
    @PreAuthorize("hasRole('ADMIN')")
    ProductPage adminProducts(@RequestParam(required = false) UUID categoryId,
                              @RequestParam(defaultValue = "") @Size(max = 100) String search,
                              @RequestParam(required = false) UUID after,
                              @RequestParam(defaultValue = "24") int limit) {
        return products.list(Channel.RETAIL, categoryId, search, after, checkedLimit(limit), true);
    }

    @GetMapping("/api/admin/products/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    ProductView adminProduct(@PathVariable UUID id) {
        return products.adminProduct(id);
    }

    @PostMapping("/api/admin/products")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseStatus(HttpStatus.CREATED)
    ProductView create(@Valid @RequestBody ProductRequest request) {
        return products.create(request);
    }

    @PutMapping("/api/admin/products/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    ProductView update(@PathVariable UUID id, @Valid @RequestBody ProductRequest request) {
        return products.update(id, request);
    }

    private int checkedLimit(int limit) {
        if (limit < 1 || limit > 50) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Limit must be between 1 and 50");
        }
        return limit;
    }

    enum Channel { RETAIL, CORPORATE }
    enum Visibility { RETAIL, CORPORATE, BOTH }

    record Price(Channel channel, int minQuantity, String unitPrice) {}
    record Image(UUID id, String altText, int sortOrder, boolean active) {}
    record ProductView(UUID id, UUID categoryId, String sku, String name, String description,
                       String specifications, boolean active, Visibility storefrontChannel, long version,
                       List<Price> prices, List<Image> images, Boolean inStock) {}
    record ProductPage(List<ProductView> items, UUID nextCursor) {}
    record PriceRequest(@NotNull Channel channel, @NotNull @Positive Integer minQuantity,
                        @NotBlank @Pattern(regexp = "(0|[1-9][0-9]{0,8})\\.[0-9]{3}") String unitPrice) {}
    record ProductRequest(@NotNull UUID categoryId, @NotBlank @Size(max = 100) String sku,
                          @NotBlank @Size(max = 300) String name,
                          @NotNull @Size(max = 10000) String description,
                          @NotNull @Size(max = 30000) String specifications,
                          @NotNull Boolean active, @NotNull Visibility storefrontChannel,
                          @NotEmpty @Size(max = 100) List<@NotNull @Valid PriceRequest> prices,
                          Long version) {}
}
