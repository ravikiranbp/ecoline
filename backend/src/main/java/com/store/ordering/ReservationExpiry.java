package com.store.ordering;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class ReservationExpiry {
    private final OrderService orders;

    ReservationExpiry(OrderService orders) {
        this.orders = orders;
    }

    @Scheduled(fixedDelay = 60000, initialDelay = 60000)
    void expire() {
        for (int i = 0; i < 100 && orders.expireOne(); i++) {
            // Each reservation is released in its own transaction.
        }
    }
}
