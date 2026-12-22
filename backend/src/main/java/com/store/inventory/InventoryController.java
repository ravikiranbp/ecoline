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
@org.springframework.boot.context.properties.EnableConfigurationProperties(InventoryProperties.class)
class InventoryController {
    private final InventoryService inventory;
    private final InventoryBrowser browser;

    InventoryController(InventoryService inventory, InventoryBrowser browser) {
        this.inventory = inventory;
        this.browser = browser;
    }

    /** Staff stock list: search (name, SKU, brand), category incl. subcategories, stock filter, sort and paging. */
    @GetMapping("/api/admin/inventory")
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER','ASSOCIATE')")
    ResponseEntity<InventoryBrowser.Page> list(@RequestParam(defaultValue = "") String search,
                                               @RequestParam(required = false) UUID categoryId,
                                               @RequestParam(defaultValue = "ALL") InventoryBrowser.Filter filter,
                                               @RequestParam(defaultValue = "CATEGORY") InventoryBrowser.Sort sort,
                                               @RequestParam(required = false) String after) {
        var query = new InventoryBrowser.Query(search, categoryId, filter, sort, InventoryBrowser.offset(after),
                InventoryBrowser.PAGE_SIZE);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(browser.list(query));
    }

    /** Counts for each stock filter and category, for the current search (and category for the filter counts). */
    @GetMapping("/api/admin/inventory/summary")
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER','ASSOCIATE')")
    ResponseEntity<InventoryBrowser.Summary> summary(@RequestParam(defaultValue = "") String search,
                                                     @RequestParam(required = false) UUID categoryId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(browser.summary(search, categoryId));
    }

    @GetMapping("/api/admin/inventory/{productId}")
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER','ASSOCIATE')")
    ResponseEntity<InventoryBrowser.Item> item(@PathVariable UUID productId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(browser.item(productId));
    }

    /** Product-specific low-stock level; send null to use the store-wide default. */
    @PutMapping("/api/admin/inventory/{productId}/low-stock-threshold")
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER')")
    ThresholdBody setThreshold(@PathVariable UUID productId, @Valid @RequestBody ThresholdBody request, Authentication actor) {
        return new ThresholdBody(inventory.setLowStockThreshold(productId, request.lowStockThreshold(), actor));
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
    record ThresholdBody(@Min(0) @Max(1_000_000) Integer lowStockThreshold) {}
}
