package com.store.catalog;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Thresholds for storefront popularity badges. Badges reflect real confirmed orders in the last 30 days only.
 *
 * @param bestSellerMinOrders   minimum confirmed orders before a product can be a best seller
 * @param bestSellerPerCategory best sellers per category (top N by 30-day orders)
 * @param popularMinOrders      minimum confirmed orders for a "N+ bought in past month" badge
 */
@Validated
@ConfigurationProperties("store.catalog.discovery")
public record DiscoveryProperties(@Min(1) @Max(10000) int bestSellerMinOrders,
                                  @Min(1) @Max(100) int bestSellerPerCategory,
                                  @Min(1) @Max(100000) int popularMinOrders) {
}
