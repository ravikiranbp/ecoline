package com.store.manager_sync;

import java.math.BigDecimal;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.store.ordering.OrderConfirmed;

/**
 * Builds the Manager sales-invoice form body.
 *
 * UNVERIFIED: Manager's published OpenAPI declares this body only as a JSON object. The field names below
 * (IssueDate, Reference, Customer, Description, Lines[Item, LineDescription, Qty, SalesUnitPrice]) must be confirmed
 * against the client's Manager instance (for example by reading an existing invoice through the API) before
 * enabling synchronization. Keep all field-name assumptions in this class.
 */
final class SalesInvoiceMapper {
    static final ZoneId KUWAIT = ZoneId.of("Asia/Kuwait");

    sealed interface Result {
        record Form(Map<String, Object> body) implements Result {}
        record MissingMappings(List<String> skus) implements Result {}
    }

    private SalesInvoiceMapper() {}

    static Result map(OrderConfirmed order, UUID customerKey, Map<UUID, UUID> itemKeys) {
        var missing = order.lines().stream().filter(line -> !itemKeys.containsKey(line.productId()))
                .map(OrderConfirmed.Line::sku).toList();
        if (!missing.isEmpty()) return new Result.MissingMappings(missing);
        var lines = new ArrayList<Map<String, Object>>();
        for (var line : order.lines()) {
            var row = new LinkedHashMap<String, Object>();
            row.put("Item", itemKeys.get(line.productId()).toString());
            row.put("LineDescription", line.name());
            row.put("Qty", BigDecimal.valueOf(line.quantity()));
            row.put("SalesUnitPrice", line.unitPrice().setScale(3));
            lines.add(row);
        }
        var body = new LinkedHashMap<String, Object>();
        body.put("IssueDate", order.confirmedAt().atZone(KUWAIT).toLocalDate().toString());
        body.put("Reference", order.orderNumber());
        body.put("Customer", customerKey.toString());
        body.put("Description", "Online order " + order.orderNumber());
        body.put("Lines", lines);
        return new Result.Form(body);
    }
}
