package com.store.ordering;

import java.util.UUID;

import com.store.customer.CustomerIdentity;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class CustomerOrdersController {
    private final CustomerIdentity customers;
    private final OrderService orders;

    CustomerOrdersController(CustomerIdentity customers, OrderService orders) {
        this.customers = customers;
        this.orders = orders;
    }

    @GetMapping("/api/customer/orders")
    ResponseEntity<OrderService.CustomerPage> list(
            @CookieValue(name = CustomerIdentity.COOKIE, required = false) String token,
            @RequestParam(required = false) UUID after) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(orders.customerOrders(customers.require(token), after));
    }

    @GetMapping("/api/customer/orders/{id}")
    ResponseEntity<OrderService.CustomerOrder> detail(
            @CookieValue(name = CustomerIdentity.COOKIE, required = false) String token, @PathVariable UUID id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(orders.customerOrder(customers.require(token), id));
    }
}
