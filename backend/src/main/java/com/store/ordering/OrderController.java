package com.store.ordering;

import java.time.Duration;
import java.util.UUID;

import com.store.customer.CustomerIdentity;
import com.store.whatsapp.WhatsAppLinks;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@ConfigurationProperties(prefix = "store.orders")
record OrderProperties(boolean associateCanConfirmPayment,
                       @DefaultValue("30m") Duration awaitingLinkReservation,
                       @DefaultValue("24h") Duration sentLinkReservation,
                       String storeWhatsappNumber) {
    OrderProperties {
        if (awaitingLinkReservation.isNegative() || awaitingLinkReservation.isZero()
                || sentLinkReservation.isNegative() || sentLinkReservation.isZero()
                || awaitingLinkReservation.getSeconds() < 1 || sentLinkReservation.getSeconds() < 1) {
            throw new IllegalArgumentException("Reservation durations must be at least one second");
        }
        storeWhatsappNumber = storeWhatsappNumber == null || storeWhatsappNumber.isBlank() ? null : storeWhatsappNumber.trim();
        if (storeWhatsappNumber != null && !storeWhatsappNumber.matches("[1-9][0-9]{6,14}")) {
            throw new IllegalArgumentException("STORE_WHATSAPP_NUMBER must use international digits without +");
        }
    }
}

@Configuration
@EnableConfigurationProperties(OrderProperties.class)
class OrderConfiguration {}

@RestController
class OrderController {
    /** Receipt plus an optional customer-to-store WhatsApp handoff link (nothing is sent by the server). */
    record CheckoutReceipt(UUID id, String orderNumber, OrderService.Status status,
                           java.time.Instant reservationExpiresAt, String whatsappUrl) {}

    private final OrderService orders;
    private final CustomerIdentity customers;
    private final OrderProperties properties;
    private final WhatsAppLinks whatsappLinks;

    OrderController(OrderService orders, CustomerIdentity customers, OrderProperties properties,
                    WhatsAppLinks whatsappLinks) {
        this.orders = orders;
        this.customers = customers;
        this.properties = properties;
        this.whatsappLinks = whatsappLinks;
    }

    private CheckoutReceipt withHandoff(OrderService.Receipt receipt) {
        var url = properties.storeWhatsappNumber() == null ? null : whatsappLinks.chat("+" + properties.storeWhatsappNumber(),
                "Hello, I placed order " + receipt.orderNumber() + " and would like the payment link.").orElse(null);
        return new CheckoutReceipt(receipt.id(), receipt.orderNumber(), receipt.status(),
                receipt.reservationExpiresAt(), url);
    }

    @PostMapping("/api/carts/{id}/checkout")
    ResponseEntity<CheckoutReceipt> checkout(@PathVariable UUID id,
            @CookieValue(name = "EUROLINE_CART", required = false) String token,
            @CookieValue(name = CustomerIdentity.COOKIE, required = false) String customerToken,
            @RequestHeader("Idempotency-Key") UUID key, @Valid @RequestBody CheckoutRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(withHandoff(
                orders.checkout(id, token, customers.optional(customerToken).orElse(null), key, request)));
    }

    @GetMapping("/api/carts/{id}/checkout-receipt")
    ResponseEntity<CheckoutReceipt> receipt(@PathVariable UUID id,
            @CookieValue(name = "EUROLINE_CART", required = false) String token,
            @CookieValue(name = CustomerIdentity.COOKIE, required = false) String customerToken,
            @RequestHeader("Idempotency-Key") UUID key) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(withHandoff(
                orders.receipt(id, token, customers.optional(customerToken).orElse(null), key)));
    }

    @GetMapping("/api/admin/orders")
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER','ASSOCIATE')")
    ResponseEntity<OrderService.Page> list(@RequestParam(defaultValue = "") String search,
                                           @RequestParam(defaultValue = "ALL") ListFilter status,
                                           @RequestParam(defaultValue = "false") boolean mine,
                                           @RequestParam(required = false) String after, Authentication authentication) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(orders.list(search, status, mine, after, authentication));
    }

    @GetMapping("/api/admin/orders/stats")
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER','ASSOCIATE')")
    ResponseEntity<OrderService.Stats> stats(Authentication authentication) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(orders.stats(authentication));
    }
    @GetMapping("/api/admin/orders/recent")
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER','ASSOCIATE')")
    ResponseEntity<java.util.List<OrderService.Summary>> recent(Authentication authentication) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(orders.recent(authentication));
    }

    @GetMapping("/api/admin/order-reminders")
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER','ASSOCIATE')")
    ResponseEntity<OrderService.ReminderPage> reminders(@RequestParam(required = false) UUID after,
                                                        Authentication authentication) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(orders.reminders(after, authentication));
    }

    @GetMapping("/api/admin/orders/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER','ASSOCIATE')")
    ResponseEntity<OrderService.Order> detail(@PathVariable UUID id, Authentication authentication) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(orders.detail(id, authentication));
    }

    @GetMapping("/api/admin/orders/assignees")
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER')")
    ResponseEntity<java.util.List<OrderService.Assignee>> assignees() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(orders.assignees());
    }

    @GetMapping("/api/admin/orders/capabilities")
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER','ASSOCIATE')")
    ResponseEntity<OrderService.Capabilities> capabilities(Authentication authentication) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(orders.capabilities(authentication));
    }

    @PostMapping("/api/admin/orders/{id}/assignment")
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER')")
    ResponseEntity<OrderService.Order> assign(@PathVariable UUID id, @Valid @RequestBody Assignment request,
                                               Authentication authentication) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(orders.assign(id, request.userId(), authentication));
    }

    @PutMapping("/api/admin/orders/{id}/payment-link")
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER','ASSOCIATE')")
    ResponseEntity<OrderService.Order> paymentLink(@PathVariable UUID id, @Valid @RequestBody PaymentLink request,
                                                    Authentication authentication) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(orders.paymentLink(id, request.url(), authentication));
    }

    @PostMapping("/api/admin/orders/{id}/link-sent")
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER','ASSOCIATE')")
    ResponseEntity<OrderService.Order> linkSent(@PathVariable UUID id, Authentication authentication) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(orders.transition(id, OrderService.Status.PAYMENT_LINK_SENT, authentication));
    }

    @PostMapping("/api/admin/orders/{id}/confirm")
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER','ASSOCIATE')")
    ResponseEntity<OrderService.Order> confirm(@PathVariable UUID id, Authentication authentication) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(orders.transition(id, OrderService.Status.ORDER_CONFIRMED, authentication));
    }

    @PostMapping("/api/admin/orders/{id}/cancel")
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER')")
    ResponseEntity<OrderService.Order> cancel(@PathVariable UUID id, Authentication authentication) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(orders.transition(id, OrderService.Status.CANCELLED, authentication));
    }

    @PostMapping("/api/admin/orders/{id}/confirm-after-cancellation")
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER','ASSOCIATE')")
    ResponseEntity<OrderService.Order> confirmAfterCancellation(@PathVariable UUID id, Authentication authentication) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(orders.confirmAfterCancellation(id, authentication));
    }

    record CheckoutRequest(@NotBlank @Size(max = 200) String name,
                           @NotBlank @Size(max = 40) String phone,
                           @Email @Size(max = 254) String email,
                           @Size(max = 2000) String address,
                           @jakarta.validation.Valid DeliveryAddress delivery,
                           @Size(max = 2000) String notes,
                           @NotBlank @Pattern(regexp = "(0|[1-9][0-9]{0,8})\\.[0-9]{3}") String expectedTotal,
                           @NotBlank @Pattern(regexp = "[0-9a-f]{64}") String expectedQuote,
                           @NotNull @AssertTrue Boolean whatsappConsent) {}
    /** Kuwait-style delivery address; latitude/longitude are set when the customer shares their location. */
    record DeliveryAddress(@NotBlank @Size(max = 80) String area, @NotBlank @Size(max = 20) String block,
                           @NotBlank @Size(max = 100) String street, @Size(max = 50) String avenue,
                           @NotBlank @Size(max = 50) String house, @Size(max = 20) String floor,
                           @Size(max = 20) String flat, @Size(max = 500) String directions,
                           @jakarta.validation.constraints.DecimalMin("-90") @jakarta.validation.constraints.DecimalMax("90")
                           java.math.BigDecimal latitude,
                           @jakarta.validation.constraints.DecimalMin("-180") @jakarta.validation.constraints.DecimalMax("180")
                           java.math.BigDecimal longitude) {}
    /** Staff order list filter: OPEN = awaiting a payment link or payment. */
    enum ListFilter { ALL, OPEN, AWAITING_PAYMENT_LINK, PAYMENT_LINK_SENT, ORDER_CONFIRMED, CANCELLED }
    record Assignment(@NotNull UUID userId) {}
    record PaymentLink(@NotBlank @Size(max = 2048) String url) {}
}
