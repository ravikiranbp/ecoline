package com.store.inventory;

import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class InventoryController {
    private final InventoryService inventory;

    InventoryController(InventoryService inventory) {
        this.inventory = inventory;
    }

    @GetMapping("/api/admin/inventory")
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER','ASSOCIATE')")
    ResponseEntity<InventoryService.StockPage> list(@RequestParam(required = false) UUID after) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(inventory.list(after));
    }

    @PostMapping("/api/admin/inventory/{productId}/adjustments")
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER','ASSOCIATE')")
    InventoryService.Stock adjust(@PathVariable UUID productId, @Valid @RequestBody Adjustment request,
                                  Authentication actor) {
        return inventory.adjust(productId, request.delta(), request.reason(), actor);
    }

    record Adjustment(@NotNull Long delta, @NotBlank @Size(max = 1000) String reason) {}
}
