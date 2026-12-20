package com.store.whatsapp;

import java.net.ConnectException;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.time.Duration;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.client.support.RestClientAdapter;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;

@HttpExchange(contentType = "application/json", accept = "application/json")
interface WhatsAppCloudClient {
    @PostExchange("/{version}/{phoneNumberId}/messages")
    CloudMessageResponse send(@PathVariable String version, @PathVariable String phoneNumberId,
                              @RequestBody CloudMessageRequest request);
}

@Configuration
@EnableConfigurationProperties(WhatsAppProperties.class)
class WhatsAppConfiguration {
    @Bean
    NotificationProvider notificationProvider(WhatsAppProperties properties, WhatsAppLinks links) {
        return switch (properties.provider()) {
            case DISABLED -> new DisabledNotificationProvider();
            case MOCK -> new MockNotificationProvider();
            case CLOUD_API -> {
                var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
                var factory = new JdkClientHttpRequestFactory(http);
                factory.setReadTimeout(Duration.ofSeconds(20));
                var client = RestClient.builder().baseUrl(properties.apiBaseUrl()).requestFactory(factory)
                        .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + properties.accessToken()).build();
                var proxy = HttpServiceProxyFactory.builderFor(RestClientAdapter.create(client)).build()
                        .createClient(WhatsAppCloudClient.class);
                yield new CloudApiNotificationProvider(proxy, properties, links);
            }
        };
    }
}

/**
 * WhatsApp Business Cloud API template sender. The API has no documented idempotency key, so responses that leave
 * the outcome unknown (timeouts after sending, 5xx, unreadable success) are reported as uncertain, never retried.
 */
class CloudApiNotificationProvider implements NotificationProvider {
    private static final Logger log = LoggerFactory.getLogger(CloudApiNotificationProvider.class);
    private final WhatsAppCloudClient client;
    private final WhatsAppProperties properties;
    private final WhatsAppLinks links;

    CloudApiNotificationProvider(WhatsAppCloudClient client, WhatsAppProperties properties, WhatsAppLinks links) {
        this.client = client;
        this.properties = properties;
        this.links = links;
    }

    @Override
    public boolean enabled() {
        return true;
    }

    @Override
    public SendResult send(OutboundMessage message) {
        var to = switch (message.recipient()) {
            case Recipient.Phone phone -> links.internationalDigits(phone.raw()).orElse(null);
            case Recipient.Staff staff -> properties.staffNumber();
        };
        if (to == null) return new SendResult.Rejected("Recipient phone number is not valid for WhatsApp", false);
        var template = switch (message.template()) {
            case ORDER_CREATED_CUSTOMER -> properties.customerOrderTemplate();
            case ORDER_CREATED_STAFF -> properties.staffOrderTemplate();
        };
        var parameters = message.bodyParameters().stream()
                .map(value -> new CloudMessageRequest.Parameter("text", sanitize(value))).toList();
        var request = new CloudMessageRequest("whatsapp", "individual", to, "template",
                new CloudMessageRequest.Template(template, new CloudMessageRequest.Language(properties.templateLanguage()),
                        List.of(new CloudMessageRequest.Component("body", parameters))));
        try {
            var response = client.send(properties.apiVersion(), properties.phoneNumberId(), request);
            if (response == null || response.messages() == null || response.messages().isEmpty()
                    || response.messages().getFirst().id() == null) {
                return new SendResult.Uncertain("Provider response did not include a message id");
            }
            return new SendResult.Accepted(response.messages().getFirst().id());
        } catch (RestClientResponseException exception) {
            int status = exception.getStatusCode().value();
            var reason = "HTTP " + status + ": " + truncate(exception.getResponseBodyAsString());
            log.warn("event=whatsapp_send_failed key={} status={}", message.idempotencyKey(), status);
            if (status == 429) return new SendResult.Rejected(reason, true);
            if (status >= 500) return new SendResult.Uncertain(reason);
            return new SendResult.Rejected(reason, false);
        } catch (ResourceAccessException exception) {
            log.warn("event=whatsapp_send_io_failure key={} error={}", message.idempotencyKey(),
                    exception.getMostSpecificCause().getClass().getSimpleName());
            return notConnected(exception)
                    ? new SendResult.Rejected("Could not connect to WhatsApp", true)
                    : new SendResult.Uncertain("Connection failed after the request may have been sent");
        } catch (RestClientException | IllegalStateException exception) {
            log.warn("event=whatsapp_send_unexpected key={} error={}", message.idempotencyKey(),
                    exception.getClass().getSimpleName());
            return new SendResult.Uncertain("Unexpected client error: " + exception.getClass().getSimpleName());
        }
    }

    private static boolean notConnected(Throwable error) {
        for (var cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConnectException || cause instanceof UnknownHostException
                    || cause instanceof HttpConnectTimeoutException) return true;
        }
        return false;
    }

    /** Template parameters may not contain newlines, tabs or more than four consecutive spaces. */
    private static String sanitize(String value) {
        var text = value == null ? "" : value.replaceAll("[\\r\\n\\t]+", " ").replaceAll(" {2,}", " ").strip();
        if (text.isEmpty()) text = "-";
        return text.length() > 500 ? text.substring(0, 500) : text;
    }

    private static String truncate(String text) {
        return text == null ? "" : text.length() > 500 ? text.substring(0, 500) : text;
    }
}
