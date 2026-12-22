package com.store.inventory;

import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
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
import org.springframework.web.bind.annotation.PutMapping;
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

    @GetMapping("/api/admin/inventory/{productId}")
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER','ASSOCIATE')")
    ResponseEntity<InventoryService.StockItem> item(@PathVariable UUID productId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(inventory.item(productId));
    }

    @PostMapping("/api/admin/inventory/{productId}/adjustments")
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER','ASSOCIATE')")
    InventoryService.Stock adjust(@PathVariable UUID productId, @Valid @RequestBody Adjustment request,
                                  Authentication actor) {
        return inventory.adjust(productId, request.delta(), request.reason(), actor);
    }

    /** Units kept back from website sale for this product (0 = sell everything available online). */
    @PutMapping("/api/admin/inventory/{productId}/online-buffer")
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER')")
    BufferResponse setBuffer(@PathVariable UUID productId, @Valid @RequestBody BufferRequest request, Authentication actor) {
        return new BufferResponse(inventory.setOnlineBuffer(productId, request.onlineBuffer(), actor));
    }

    record Adjustment(@NotNull Long delta, @NotBlank @Size(max = 1000) String reason) {}
    record BufferRequest(@NotNull @Min(0) @Max(1_000_000) Long onlineBuffer) {}
    record BufferResponse(long onlineBuffer) {}
}
