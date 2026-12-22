package com.store.ordering;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** "Customers also bought": product IDs only; the storefront loads visible product details via the catalog API. */
@RestController
class AlsoBoughtController {
    private static final int LIMIT = 8;
    private final PurchaseHistory history;

    AlsoBoughtController(PurchaseHistory history) {
        this.history = history;
    }

    @GetMapping("/api/products/{id}/also-bought")
    ResponseEntity<List<UUID>> alsoBought(@PathVariable UUID id) {
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofMinutes(5)).cachePublic())
                .body(history.boughtTogether(id, LIMIT));
    }
}
