package com.store.reviews;

import java.time.Duration;
import java.util.UUID;

import com.store.customer.CustomerIdentity;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class ReviewController {
    record SubmitReview(@NotNull UUID productId, @NotNull @Min(1) @Max(5) Integer rating,
                        @NotBlank @Size(max = 120) String title, @NotBlank @Size(max = 2000) String body) {}

    private final ReviewService reviews;
    private final CustomerIdentity customers;

    ReviewController(ReviewService reviews, CustomerIdentity customers) {
        this.reviews = reviews;
        this.customers = customers;
    }

    /** Approved reviews only, newest first, with the rating summary. */
    @GetMapping("/api/products/{id}/reviews")
    ResponseEntity<ReviewService.ProductReviews> list(@PathVariable UUID id, @RequestParam(required = false) UUID after) {
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofMinutes(1)).cachePublic())
                .body(reviews.approved(id, after));
    }

    @GetMapping("/api/customer/reviews/eligibility")
    ResponseEntity<ReviewService.EligibilityView> eligibility(
            @CookieValue(name = CustomerIdentity.COOKIE, required = false) String token, @RequestParam UUID productId) {
        UUID customerId;
        try {
            customerId = customers.optional(token).orElse(null);
        } catch (ResponseStatusException expired) {
            customerId = null;
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(reviews.eligibility(customerId, productId));
    }

    @PostMapping("/api/customer/reviews")
    ResponseEntity<ReviewService.Submitted> submit(
            @CookieValue(name = CustomerIdentity.COOKIE, required = false) String token,
            @Valid @RequestBody SubmitReview request) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(reviews.submit(customers.require(token), request));
    }
}
