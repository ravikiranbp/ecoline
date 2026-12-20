package com.store.manager_sync;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.support.RestClientAdapter;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PutExchange;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;

/**
 * Manager.io API2 client. Paths and the X-API-KEY header follow Manager's published OpenAPI
 * (https://manager.readme.io). Request and response bodies are not specified there; see {@link SalesInvoiceMapper}.
 */
@HttpExchange(contentType = "application/json", accept = "application/json")
interface ManagerApi2Client {
    @PutExchange("/sales-invoice-form/{key}")
    ResponseEntity<Void> putSalesInvoice(@PathVariable UUID key, @RequestBody Map<String, Object> form);

    @GetExchange("/inventory-items")
    String inventoryItems(@RequestParam int skip, @RequestParam int pageSize);
}

@Configuration
@EnableAsync
@EnableConfigurationProperties(ManagerProperties.class)
class ManagerSyncConfiguration {
    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    static final Duration READ_TIMEOUT = Duration.ofSeconds(30);

    @Bean
    ManagerApi2Client managerApi2Client(ManagerProperties properties) {
        var http = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(READ_TIMEOUT);
        var builder = RestClient.builder().requestFactory(factory);
        if (properties.enabled()) {
            builder.baseUrl(properties.apiUrl().trim()).defaultHeader("X-API-KEY", properties.apiKey());
        } else {
            // Never used while disabled; any accidental call fails instead of reaching a real server.
            builder.baseUrl("http://disabled.invalid/api2");
        }
        return HttpServiceProxyFactory.builderFor(RestClientAdapter.create(builder.build())).build()
                .createClient(ManagerApi2Client.class);
    }
}
