package com.store.whatsapp;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "store.whatsapp")
record WhatsAppProperties(Provider provider, String defaultCountryCode, String staffNumber,
                          String apiBaseUrl, String apiVersion, String phoneNumberId, String accessToken,
                          String templateLanguage, String customerOrderTemplate, String staffOrderTemplate) {
    enum Provider { DISABLED, MOCK, CLOUD_API }

    WhatsAppProperties {
        if (provider == null) throw new IllegalArgumentException("store.whatsapp.provider is required");
        if (defaultCountryCode == null || !defaultCountryCode.matches("[1-9][0-9]{0,3}")) {
            throw new IllegalArgumentException("WHATSAPP_DEFAULT_COUNTRY_CODE must be 1-4 digits");
        }
        staffNumber = blankToNull(staffNumber);
        if (staffNumber != null && !staffNumber.matches("[1-9][0-9]{6,14}")) {
            throw new IllegalArgumentException("STAFF_WHATSAPP_NUMBER must use international digits without +");
        }
        if (provider == Provider.CLOUD_API) {
            require(apiBaseUrl != null && apiBaseUrl.startsWith("https://"), "WHATSAPP_API_BASE_URL must use HTTPS");
            require(apiVersion != null && apiVersion.matches("v[0-9]+\\.[0-9]+"), "WHATSAPP_API_VERSION (e.g. v23.0) is required");
            require(phoneNumberId != null && phoneNumberId.matches("[0-9]{5,30}"), "WHATSAPP_PHONE_NUMBER_ID is required");
            require(accessToken != null && !accessToken.isBlank(), "WHATSAPP_ACCESS_TOKEN is required");
            require(templateLanguage != null && templateLanguage.matches("[a-z]{2,3}(_[A-Z]{2})?"),
                    "WHATSAPP_TEMPLATE_LANGUAGE (e.g. en or ar) is required");
            require(customerOrderTemplate != null && customerOrderTemplate.matches("[a-z0-9_]{1,512}"),
                    "WHATSAPP_CUSTOMER_ORDER_TEMPLATE is required");
            require(staffOrderTemplate != null && staffOrderTemplate.matches("[a-z0-9_]{1,512}"),
                    "WHATSAPP_STAFF_ORDER_TEMPLATE is required");
            require(staffNumber != null, "STAFF_WHATSAPP_NUMBER is required");
        }
    }

    @Override
    public String toString() {
        return "WhatsAppProperties[provider=" + provider + "]";
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalArgumentException(message);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
