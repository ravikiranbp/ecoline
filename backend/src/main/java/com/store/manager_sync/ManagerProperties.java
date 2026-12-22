package com.store.manager_sync;

import java.net.URI;
import java.time.Duration;
import java.util.UUID;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param stockMaster when true, Manager.io is the stock master: confirmed stock differences are applied to this store's
 *                    on-hand stock (audited). When false (default), differences are only reported.
 */
@ConfigurationProperties(prefix = "store.manager")
record ManagerProperties(boolean enabled, String apiUrl, String apiKey, UUID retailCustomerKey,
                         Duration reconcileInterval, boolean stockMaster) {
    ManagerProperties {
        if (stockMaster && !enabled) {
            throw new IllegalArgumentException("MANAGER_STOCK_MASTER requires MANAGER_SYNC_ENABLED=true");
        }
        if (reconcileInterval == null || reconcileInterval.compareTo(Duration.ofMinutes(1)) < 0) {
            throw new IllegalArgumentException("MANAGER_RECONCILE_INTERVAL must be at least PT1M");
        }
        if (enabled) {
            if (apiUrl == null || apiUrl.isBlank()) throw new IllegalArgumentException("MANAGER_API_URL is required");
            var uri = URI.create(apiUrl.trim());
            var local = "localhost".equals(uri.getHost()) || "127.0.0.1".equals(uri.getHost());
            if (!"https".equals(uri.getScheme()) && !(local && "http".equals(uri.getScheme()))) {
                throw new IllegalArgumentException("MANAGER_API_URL must use HTTPS (HTTP is allowed only for localhost)");
            }
            if (!uri.getPath().endsWith("/api2")) {
                throw new IllegalArgumentException("MANAGER_API_URL must end with /api2");
            }
            if (apiKey == null || apiKey.isBlank()) throw new IllegalArgumentException("MANAGER_API_KEY is required");
            if (retailCustomerKey == null) {
                throw new IllegalArgumentException("MANAGER_RETAIL_CUSTOMER_KEY is required");
            }
        }
    }

    @Override
    public String toString() {
        return "ManagerProperties[enabled=" + enabled + ", apiUrl=" + apiUrl + ", stockMaster=" + stockMaster + "]";
    }
}
