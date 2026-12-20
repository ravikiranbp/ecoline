package com.store.whatsapp;

import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Development provider: logs a masked summary and reports acceptance without contacting WhatsApp. */
class MockNotificationProvider implements NotificationProvider {
    private static final Logger log = LoggerFactory.getLogger(MockNotificationProvider.class);

    @Override
    public boolean enabled() {
        return true;
    }

    @Override
    public SendResult send(OutboundMessage message) {
        var recipient = switch (message.recipient()) {
            case Recipient.Phone phone -> mask(phone.raw());
            case Recipient.Staff staff -> "staff";
        };
        log.info("event=whatsapp_mock_send key={} template={} recipient={} parameter_count={}",
                message.idempotencyKey(), message.template(), recipient, message.bodyParameters().size());
        return new SendResult.Accepted("mock-" + UUID.nameUUIDFromBytes(
                message.idempotencyKey().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    static String mask(String phone) {
        var digits = phone == null ? "" : phone.replaceAll("[^0-9]", "");
        return digits.length() <= 3 ? "***" : "***" + digits.substring(digits.length() - 3);
    }
}

class DisabledNotificationProvider implements NotificationProvider {
    @Override
    public boolean enabled() {
        return false;
    }

    @Override
    public SendResult send(OutboundMessage message) {
        return new SendResult.Rejected("WhatsApp provider is disabled", false);
    }
}

record CloudMessageRequest(String messaging_product, String recipient_type, String to, String type,
                           Template template) {
    record Template(String name, Language language, List<Component> components) {}
    record Language(String code) {}
    record Component(String type, List<Parameter> parameters) {}
    record Parameter(String type, String text) {}
}

// Jackson 3 retains its annotations in com.fasterxml.jackson.annotation.
@JsonIgnoreProperties(ignoreUnknown = true)
record CloudMessageResponse(List<Message> messages) {
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Message(String id) {}
}
