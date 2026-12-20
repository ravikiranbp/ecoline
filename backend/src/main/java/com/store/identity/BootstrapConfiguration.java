package com.store.identity;

import java.nio.charset.StandardCharsets;
import java.util.Set;

import jakarta.validation.Validator;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class BootstrapConfiguration {
    @Bean
    @ConditionalOnProperty(name = "store.bootstrap.enabled", havingValue = "true")
    ApplicationRunner bootstrapAdmin(
            StaffService staff, Validator validator,
            @Value("${BOOTSTRAP_ADMIN_EMAIL}") String email,
            @Value("${BOOTSTRAP_ADMIN_DISPLAY_NAME}") String displayName,
            @Value("${BOOTSTRAP_ADMIN_PASSWORD}") String password) {
        return args -> {
            var request = new StaffController.CreateStaffRequest(
                    email, displayName, password, Set.of(StaffController.Role.ADMIN));
            if (!validator.validate(request).isEmpty()
                    || password.getBytes(StandardCharsets.UTF_8).length > 72) {
                throw new IllegalArgumentException("Invalid bootstrap administrator configuration");
            }
            staff.bootstrap(request);
        };
    }
}
