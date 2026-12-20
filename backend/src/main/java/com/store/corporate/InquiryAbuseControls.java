package com.store.corporate;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@EnableScheduling
class InquiryAbuseConfiguration implements WebMvcConfigurer {
    private final InquiryRateLimitInterceptor interceptor;

    InquiryAbuseConfiguration(InquiryRateLimitInterceptor interceptor) {
        this.interceptor = interceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(interceptor).addPathPatterns("/api/corporate/inquiries");
    }
}

@Component
class InquiryRateLimitInterceptor implements HandlerInterceptor {
    static final String CHALLENGE_REQUIRED = InquiryRateLimitInterceptor.class.getName() + ".challengeRequired";
    private static final Logger log = LoggerFactory.getLogger(InquiryRateLimitInterceptor.class);
    private final InquiryAbuseControls controls;

    InquiryRateLimitInterceptor(InquiryAbuseControls controls) {
        this.controls = controls;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!"POST".equals(request.getMethod())) return true;
        var result = controls.recordAttempt(request.getRemoteAddr());
        if (result.allowed()) {
            request.setAttribute(CHALLENGE_REQUIRED, result.challengeRequired());
            return true;
        }
        response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(result.retryAfterSeconds()));
        log.warn("event=corporate_inquiry_rate_limited");
        throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                "Too many inquiry attempts. Please try again later.");
    }
}

@Component
class InquiryAbuseControls {
    private final JdbcTemplate jdbc;

    InquiryAbuseControls(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    record LimitResult(boolean allowed, long retryAfterSeconds, boolean challengeRequired) {}

    @Transactional
    LimitResult recordAttempt(String clientAddress) {
        return jdbc.queryForObject("""
                with saved as (
                    insert into corporate_inquiry_rate_limits (client_address, attempts, updated_at)
                    values (?::inet, array[clock_timestamp()], clock_timestamp())
                    on conflict (client_address) do update set
                        attempts = array(
                            select attempt from unnest(array_append(
                                corporate_inquiry_rate_limits.attempts, clock_timestamp())) as attempt
                            where attempt > clock_timestamp() - interval '5 minutes'
                            order by attempt desc limit 11
                        ),
                        updated_at = clock_timestamp()
                    returning attempts
                )
                select cardinality(attempts) <= 10,
                    greatest(1, ceil(extract(epoch from
                        (attempts[10] + interval '5 minutes' - clock_timestamp()))))::bigint,
                    coalesce(attempts[6] > clock_timestamp() - interval '2 minutes', false)
                from saved
                """, (rs, row) -> new LimitResult(rs.getBoolean(1), rs.getLong(2), rs.getBoolean(3)), clientAddress);
    }

    void rejectDuplicate(UUID productId, String name, String phone, String email, String message) {
        var fingerprint = fingerprint(productId, name, phone, email, message);
        var inserted = jdbc.query("""
                insert into corporate_inquiry_deduplication (fingerprint, expires_at)
                values (?, now() + interval '2 minutes')
                on conflict (fingerprint) do update set expires_at = excluded.expires_at
                where corporate_inquiry_deduplication.expires_at <= now()
                returning 1
                """, (rs, row) -> rs.getInt(1), fingerprint);
        if (inserted.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "This inquiry was already submitted. Please wait before sending it again.");
        }
    }

    private static byte[] fingerprint(UUID productId, String name, String phone, String email, String message) {
        final MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
        var values = new String[] { productId.toString(), normalize(name),
                phone.replaceAll("[^0-9]", ""), normalize(email == null ? "" : email), normalize(message) };
        for (var value : values) {
            var bytes = value.getBytes(StandardCharsets.UTF_8);
            digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
            digest.update(bytes);
        }
        return digest.digest();
    }

    private static String normalize(String value) {
        return value.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    @Scheduled(fixedDelay = 60000, initialDelay = 60000)
    void cleanup() {
        jdbc.update("delete from corporate_inquiry_rate_limits where updated_at < now() - interval '10 minutes'");
        jdbc.update("delete from corporate_inquiry_deduplication where expires_at <= now()");
    }
}
