package com.store.ordering;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
class CheckoutRateLimitConfiguration implements WebMvcConfigurer {
    private final CheckoutRateLimitInterceptor interceptor;

    CheckoutRateLimitConfiguration(CheckoutRateLimitInterceptor interceptor) {
        this.interceptor = interceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(interceptor).addPathPatterns("/api/carts/{id}/checkout");
    }
}

@Component
class CheckoutRateLimitInterceptor implements HandlerInterceptor {
    private static final Logger log = LoggerFactory.getLogger(CheckoutRateLimitInterceptor.class);
    private final CheckoutRateLimit limits;

    CheckoutRateLimitInterceptor(CheckoutRateLimit limits) {
        this.limits = limits;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!"POST".equals(request.getMethod())) return true;
        var result = limits.recordAttempt(request.getRemoteAddr());
        if (result.allowed()) return true;
        response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(result.retryAfterSeconds()));
        log.warn("event=checkout_rate_limited");
        throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                "Too many checkout attempts. Please try again later.");
    }
}

@Component
class CheckoutRateLimit {
    private final JdbcTemplate jdbc;

    CheckoutRateLimit(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    record Result(boolean allowed, long retryAfterSeconds) {}

    @Transactional
    Result recordAttempt(String clientAddress) {
        return jdbc.queryForObject("""
                with saved as (
                    insert into checkout_rate_limits (client_address, attempts, updated_at)
                    values (?::inet, array[clock_timestamp()], clock_timestamp())
                    on conflict (client_address) do update set
                        attempts = array(
                            select attempt from unnest(array_append(
                                checkout_rate_limits.attempts, clock_timestamp())) as attempt
                            where attempt > clock_timestamp() - interval '5 minutes'
                            order by attempt desc limit 11
                        ),
                        updated_at = clock_timestamp()
                    returning attempts
                )
                select cardinality(attempts) <= 10,
                    greatest(1, ceil(extract(epoch from
                        (attempts[10] + interval '5 minutes' - clock_timestamp()))))::bigint
                from saved
                """, (rs, row) -> new Result(rs.getBoolean(1), rs.getLong(2)), clientAddress);
    }

    @Scheduled(fixedDelay = 60000, initialDelay = 60000)
    void cleanup() {
        jdbc.update("delete from checkout_rate_limits where updated_at < now() - interval '10 minutes'");
    }
}
