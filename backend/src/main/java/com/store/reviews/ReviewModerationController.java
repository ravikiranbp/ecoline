package com.store.reviews;

import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@PreAuthorize("hasAnyRole('ADMIN','MANAGER')")
class ReviewModerationController {
    private final ReviewService reviews;

    ReviewModerationController(ReviewService reviews) {
        this.reviews = reviews;
    }

    @GetMapping("/api/admin/reviews")
    ResponseEntity<ReviewService.QueuePage> queue(@RequestParam(defaultValue = "PENDING") ReviewService.Status status,
                                                  @RequestParam(required = false) UUID after) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(reviews.queue(status, after));
    }

    @PostMapping("/api/admin/reviews/{id}/approve")
    ResponseEntity<Void> approve(@PathVariable UUID id, Authentication authentication) {
        reviews.moderate(id, ReviewService.Status.APPROVED, authentication);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/api/admin/reviews/{id}/reject")
    ResponseEntity<Void> reject(@PathVariable UUID id, Authentication authentication) {
        reviews.moderate(id, ReviewService.Status.REJECTED, authentication);
        return ResponseEntity.noContent().build();
    }
}
