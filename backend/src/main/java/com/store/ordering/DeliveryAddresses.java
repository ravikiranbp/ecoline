package com.store.ordering;

import java.math.RoundingMode;
import java.util.ArrayList;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Turns a structured Kuwait delivery address into the single address text staff read on the order. */
final class DeliveryAddresses {
    private DeliveryAddresses() {}

    /** The order's address text: composed from {@code delivery} when given, otherwise the free-text address. */
    static String text(OrderController.CheckoutRequest request) {
        var delivery = request.delivery();
        if (delivery == null) {
            if (request.address() == null || request.address().isBlank()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A delivery address is required");
            }
            return request.address().trim();
        }
        if ((delivery.latitude() == null) != (delivery.longitude() == null)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Location needs both latitude and longitude");
        }
        var parts = new ArrayList<String>();
        parts.add(delivery.area().trim());
        parts.add("Block " + delivery.block().trim());
        parts.add("Street " + delivery.street().trim());
        if (present(delivery.avenue())) parts.add("Avenue " + delivery.avenue().trim());
        parts.add("House/Building " + delivery.house().trim());
        if (present(delivery.floor())) parts.add("Floor " + delivery.floor().trim());
        if (present(delivery.flat())) parts.add("Flat " + delivery.flat().trim());
        var text = new StringBuilder(String.join(", ", parts));
        if (present(delivery.directions())) text.append("\nDirections: ").append(delivery.directions().trim());
        var map = mapLink(delivery);
        if (map != null) text.append("\nLocation: ").append(map);
        return text.toString();
    }

    static String mapLink(OrderController.DeliveryAddress delivery) {
        if (delivery == null || delivery.latitude() == null || delivery.longitude() == null) return null;
        return "https://www.google.com/maps?q=" + delivery.latitude().setScale(6, RoundingMode.HALF_UP).toPlainString()
                + "," + delivery.longitude().setScale(6, RoundingMode.HALF_UP).toPlainString();
    }

    private static boolean present(String value) {
        return value != null && !value.isBlank();
    }
}
