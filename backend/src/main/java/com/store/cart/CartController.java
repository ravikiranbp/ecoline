package com.store.cart;

import java.util.UUID;

import com.store.customer.CustomerIdentity;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class CartController {
    private static final String COOKIE = "EUROLINE_CART";
    private final CartService carts;
    private final CustomerIdentity customers;
    private final boolean secureCookie;

    CartController(CartService carts, CustomerIdentity customers,
                   @Value("${server.servlet.session.cookie.secure:true}") boolean secureCookie) {
        this.carts = carts;
        this.customers = customers;
        this.secureCookie = secureCookie;
    }

    @PostMapping("/api/carts")
    ResponseEntity<CartId> create(@CookieValue(name = COOKIE, required = false) String token,
            @CookieValue(name = CustomerIdentity.COOKIE, required = false) String customerToken) {
        var cart = carts.create(token, customers.optional(customerToken).orElse(null));
        var response = ResponseEntity.status(cart.created() ? 201 : 200).cacheControl(CacheControl.noStore());
        if (cart.token() != null) {
            var cookie = ResponseCookie.from(COOKIE, cart.token()).httpOnly(true).secure(secureCookie)
                    .sameSite("Strict").path("/api/carts").build();
            response.header(HttpHeaders.SET_COOKIE, cookie.toString());
        }
        return response.body(new CartId(cart.id(), cart.mergeWarning()));
    }

    @GetMapping("/api/carts/current")
    ResponseEntity<CartService.Cart> current(@CookieValue(name = COOKIE, required = false) String token,
            @CookieValue(name = CustomerIdentity.COOKIE, required = false) String customerToken) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(carts.current(token, customers.optional(customerToken).orElse(null)));
    }

    @PutMapping("/api/carts/{id}/items/{productId}")
    ResponseEntity<CartService.Cart> put(@PathVariable UUID id, @PathVariable UUID productId,
                                        @CookieValue(name = COOKIE, required = false) String token,
                                        @CookieValue(name = CustomerIdentity.COOKIE, required = false) String customerToken,
                                        @Valid @RequestBody Quantity quantity) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(carts.setQuantity(id, productId, quantity.quantity(), token,
                        customers.optional(customerToken).orElse(null)));
    }

    @PostMapping("/api/carts/{id}/items/{productId}")
    ResponseEntity<CartService.Cart> add(@PathVariable UUID id, @PathVariable UUID productId,
                                        @CookieValue(name = COOKIE, required = false) String token,
                                        @CookieValue(name = CustomerIdentity.COOKIE, required = false) String customerToken,
                                        @Valid @RequestBody Quantity quantity) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(carts.add(id, productId, quantity.quantity(), token,
                        customers.optional(customerToken).orElse(null)));
    }

    @DeleteMapping("/api/carts/{id}/items/{productId}")
    ResponseEntity<CartService.Cart> delete(@PathVariable UUID id, @PathVariable UUID productId,
                                           @CookieValue(name = COOKIE, required = false) String token,
            @CookieValue(name = CustomerIdentity.COOKIE, required = false) String customerToken) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(carts.remove(id, productId, token, customers.optional(customerToken).orElse(null)));
    }

    record CartId(UUID id, String mergeWarning) {}
    record Quantity(@NotNull @Positive @Max(1000000) Long quantity) {}
}
