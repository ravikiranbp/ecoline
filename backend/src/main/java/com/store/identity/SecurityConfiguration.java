package com.store.identity;

import java.io.IOException;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
@EnableMethodSecurity
class SecurityConfiguration {
    private record UserRow(java.util.UUID id, String email, String hash, boolean enabled, long version) {}

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    UserDetailsService userDetailsService(JdbcTemplate jdbc) {
        return username -> {
            var users = jdbc.query("""
                    select id, email, password_hash, enabled, security_version
                    from users where email = lower(trim(?))
                    """, (rs, row) -> new UserRow(rs.getObject("id", java.util.UUID.class),
                        rs.getString("email"), rs.getString("password_hash"),
                        rs.getBoolean("enabled"), rs.getLong("security_version")), username);
            if (users.isEmpty()) {
                throw new UsernameNotFoundException("Invalid credentials");
            }
            var user = users.getFirst();
            var roles = jdbc.query("select role_code from user_roles where user_id = ?",
                    (rs, row) -> new SimpleGrantedAuthority("ROLE_" + rs.getString(1)), user.id());
            return new StaffPrincipal(user.email(), user.hash(), user.enabled(), user.version(), roles);
        };
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, JdbcTemplate jdbc) throws Exception {
        http
            .authorizeHttpRequests(authorize -> authorize
                // Async dispatches (SSE completion/timeout) continue a request that was already authorized.
                .dispatcherTypeMatchers(DispatcherType.ASYNC).permitAll()
                .requestMatchers("/api/session/csrf", "/api/admin/session").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/customer/session").permitAll()
                .requestMatchers(HttpMethod.DELETE, "/api/customer/session").permitAll()
                .requestMatchers(HttpMethod.PUT, "/api/customer/password").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/customer/me", "/api/customer/orders",
                        "/api/customer/orders/**", "/api/customer/reviews/eligibility").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/customer/reviews").permitAll()
                .requestMatchers("/api/carts", "/api/carts/**").permitAll()
                .requestMatchers("/api/corporate", "/api/corporate/**").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/categories", "/api/products", "/api/products/**").permitAll()
                .requestMatchers("/api/admin/**").authenticated()
                .anyRequest().denyAll())
            .csrf(csrf -> csrf.csrfTokenRepository(new HttpSessionCsrfTokenRepository()))
            .formLogin(form -> form
                .loginProcessingUrl("/api/admin/session")
                .successHandler((request, response, authentication) -> response.setStatus(204))
                .failureHandler((request, response, exception) ->
                    problem(response, HttpStatus.UNAUTHORIZED, "Invalid credentials")))
            .logout(logout -> logout
                .logoutRequestMatcher(PathPatternRequestMatcher.withDefaults()
                        .matcher(HttpMethod.DELETE, "/api/admin/session"))
                .logoutSuccessHandler((request, response, authentication) -> response.setStatus(204)))
            .exceptionHandling(errors -> errors
                .authenticationEntryPoint((request, response, exception) ->
                    problem(response, HttpStatus.UNAUTHORIZED, "Authentication required"))
                .accessDeniedHandler((request, response, exception) ->
                    problem(response, HttpStatus.FORBIDDEN, "Access denied")))
            .addFilterBefore(new OncePerRequestFilter() {
                @Override
                protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                                FilterChain chain) throws ServletException, IOException {
                    var auth = SecurityContextHolder.getContext().getAuthentication();
                    if (auth != null && auth.isAuthenticated()
                            && !(auth instanceof AnonymousAuthenticationToken)) {
                        boolean valid = false;
                        if (auth.getPrincipal() instanceof StaffPrincipal principal) {
                            valid = Boolean.TRUE.equals(jdbc.queryForObject("""
                                select exists(select 1 from users
                                where email = ? and enabled and security_version = ?)
                                """, Boolean.class, principal.getUsername(), principal.securityVersion()));
                        }
                        if (!valid) {
                            var session = request.getSession(false);
                            if (session != null) {
                                session.invalidate();
                            }
                            SecurityContextHolder.clearContext();
                            problem(response, HttpStatus.UNAUTHORIZED, "Session expired");
                            return;
                        }
                    }
                    chain.doFilter(request, response);
                }
            }, AuthorizationFilter.class);
        return http.build();
    }

    private static void problem(HttpServletResponse response, HttpStatus status, String title)
            throws IOException {
        response.setStatus(status.value());
        response.setContentType("application/problem+json");
        response.getWriter().write(
                "{\"status\":" + status.value() + ",\"title\":\"" + title + "\"}");
    }
}
