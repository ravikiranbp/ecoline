package com.store.identity;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@ContextConfiguration(classes = SecurityTests.TestConfig.class)
class SecurityTests {
    @Autowired
    WebApplicationContext context;
    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void adminEndpointRequiresAuthenticationAndRole() throws Exception {
        mvc.perform(get("/api/admin/test")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/test").with(user(staff("ASSOCIATE"))))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/test").with(user(staff("ADMIN"))))
                .andExpect(status().isOk());
    }

    @Test
    void stateChangesRequireCsrf() throws Exception {
        mvc.perform(post("/api/admin/test").with(user(staff("ADMIN"))))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/admin/test").with(user(staff("ADMIN"))).with(csrf()))
                .andExpect(status().isOk());
    }

    @Test
    void logoutRequiresCsrf() throws Exception {
        mvc.perform(delete("/api/admin/session").with(user(staff("ADMIN"))))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/admin/session").with(user(staff("ADMIN"))).with(csrf()))
                .andExpect(status().isNoContent());
    }

    @Test
    void changedSecurityVersionRejectsExistingSession() throws Exception {
        var jdbc = context.getBean(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq("revoked"), eq(7L))).thenReturn(false);
        var principal = new StaffPrincipal("revoked", "password", true, 7,
                java.util.List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
        mvc.perform(get("/api/admin/test").with(user(principal)))
                .andExpect(status().isUnauthorized());
    }

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @Import({SecurityConfiguration.class, TestController.class})
    static class TestConfig {
        @Bean
        JdbcTemplate jdbcTemplate() {
            var jdbc = mock(JdbcTemplate.class);
            when(jdbc.queryForObject(anyString(), eq(Boolean.class), anyString(), anyLong())).thenReturn(true);
            return jdbc;
        }
    }

    private static StaffPrincipal staff(String role) {
        return new StaffPrincipal("staff", "password", true, 0,
                java.util.List.of(new SimpleGrantedAuthority("ROLE_" + role)));
    }

    @RestController
    static class TestController {
        @GetMapping("/api/admin/test")
        @PreAuthorize("hasRole('ADMIN')")
        void read() {}

        @PostMapping("/api/admin/test")
        @PreAuthorize("hasRole('ADMIN')")
        void write() {}
    }
}
