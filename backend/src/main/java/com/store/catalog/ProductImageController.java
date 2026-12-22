package com.store.catalog;

import java.io.IOException;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
class ProductImageController {
    private final ProductImageService images;

    ProductImageController(ProductImageService images) {
        this.images = images;
    }

    @PostMapping("/api/admin/products/{productId}/images")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseStatus(HttpStatus.CREATED)
    ProductController.Image upload(@PathVariable UUID productId, @RequestParam("file") MultipartFile file,
                                   @RequestParam String altText) throws IOException {
        return images.upload(productId, file, altText);
    }

    @PutMapping("/api/admin/products/{productId}/images/{imageId}/visibility")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void visibility(@PathVariable UUID productId, @PathVariable UUID imageId,
                    @jakarta.validation.Valid @RequestBody VisibilityRequest request) {
        images.setVisibility(productId, imageId, request.active());
    }

    @PutMapping("/api/admin/products/{productId}/images/order")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void reorder(@PathVariable UUID productId, @jakarta.validation.Valid @RequestBody OrderRequest request) {
        images.reorder(productId, request.imageIds());
    }

    @DeleteMapping("/api/admin/products/{productId}/images/{imageId}")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void delete(@PathVariable UUID productId, @PathVariable UUID imageId) {
        images.delete(productId, imageId);
    }

    @GetMapping("/api/products/{productId}/images/{imageId}")
    ResponseEntity<byte[]> image(@PathVariable UUID productId, @PathVariable UUID imageId) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("image/webp"))
                .cacheControl(CacheControl.noStore()).header("X-Content-Type-Options", "nosniff")
                .body(images.publicImage(productId, imageId));
    }

    @GetMapping("/api/admin/products/{productId}/images/{imageId}")
    @PreAuthorize("hasRole('ADMIN')")
    ResponseEntity<byte[]> adminImage(@PathVariable UUID productId, @PathVariable UUID imageId) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("image/webp"))
                .cacheControl(CacheControl.noStore()).header("X-Content-Type-Options", "nosniff")
                .body(images.adminImage(productId, imageId));
    }

    record VisibilityRequest(@jakarta.validation.constraints.NotNull Boolean active) {}
    record OrderRequest(@jakarta.validation.constraints.NotNull @jakarta.validation.constraints.Size(max = 50)
                        java.util.List<@jakarta.validation.constraints.NotNull UUID> imageIds) {}
}
