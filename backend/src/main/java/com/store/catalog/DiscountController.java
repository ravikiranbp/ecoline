package com.store.catalog;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@PreAuthorize("hasRole('ADMIN')")
class DiscountController {
    private final DiscountService discounts;

    DiscountController(DiscountService discounts) {
        this.discounts = discounts;
    }

    @GetMapping("/api/admin/discounts")
    ResponseEntity<List<Discount>> list(@RequestParam(required = false) UUID appliesTo) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(discounts.list(appliesTo));
    }

    @PostMapping("/api/admin/discounts")
    @ResponseStatus(HttpStatus.CREATED)
    Discount create(@Valid @RequestBody DiscountRequest request, Authentication actor) {
        return discounts.create(request, actor);
    }

    @PutMapping("/api/admin/discounts/{id}")
    Discount update(@PathVariable UUID id, @Valid @RequestBody DiscountRequest request, Authentication actor) {
        return discounts.update(id, request, actor);
    }

    @DeleteMapping("/api/admin/discounts/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable UUID id, Authentication actor) {
        discounts.delete(id, actor);
    }

    /** List price and current price after discounts, per price tier, for the product editor. */
    @GetMapping("/api/admin/products/{id}/pricing")
    ResponseEntity<List<TierPrice>> pricing(@PathVariable UUID id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(discounts.pricing(id));
    }

    enum Scope { PRODUCT, CATEGORY }
    enum Channel { RETAIL, CORPORATE, BOTH }
    enum Kind { PERCENT, AMOUNT }
    enum Status { RUNNING, SCHEDULED, ENDED, PAUSED }

    record Discount(UUID id, Scope scope, UUID productId, String productName, UUID categoryId, String categoryName,
                    Channel channel, Kind kind, String value, String label, OffsetDateTime startsAt,
                    OffsetDateTime endsAt, boolean active, Status status, long version) {}
    record DiscountRequest(@NotNull Scope scope, UUID productId, UUID categoryId, @NotNull Channel channel,
                           @NotNull Kind kind,
                           @NotBlank @Pattern(regexp = "(0|[1-9][0-9]{0,8})(\\.[0-9]{1,3})?") String value,
                           @Size(max = 60) String label, OffsetDateTime startsAt, OffsetDateTime endsAt,
                           @NotNull Boolean active, Long version) {}
    record TierPrice(ProductController.Channel channel, int minQuantity, String listPrice, String unitPrice,
                     String discountLabel) {}
}
