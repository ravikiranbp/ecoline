package com.store.ordering;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import com.store.identity.StaffIdentity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
class OrderStreamController {
    private final OrderStream stream;
    private final StaffIdentity identities;

    OrderStreamController(OrderStream stream, StaffIdentity identities) {
        this.stream = stream;
        this.identities = identities;
    }

    @GetMapping(path = "/api/admin/orders/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER','ASSOCIATE')")
    ResponseEntity<SseEmitter> stream(Authentication authentication) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Accel-Buffering", "no")
                .body(stream.subscribe(identities.sessionStamp(authentication)));
    }
}

/**
 * Pushes an "orders-changed" signal (no order data) to connected staff. Clients re-read orders through the normal
 * role-checked API. Each instance polls a fingerprint of recently changed orders, so changes made on any instance
 * are signalled. Subscribers whose account is disabled or changed are disconnected.
 */
@Component
class OrderStream {
    private static final Logger log = LoggerFactory.getLogger(OrderStream.class);
    private static final int MAX_SUBSCRIBERS = 200;
    private static final int MAX_PER_USER = 5;
    private static final Duration TIMEOUT = Duration.ofMinutes(30);
    private static final Duration HEARTBEAT = Duration.ofSeconds(25);
    private record Subscriber(SseEmitter emitter, StaffIdentity.SessionStamp stamp) {}

    private final JdbcTemplate jdbc;
    private final StaffIdentity identities;
    private final Set<Subscriber> subscribers = ConcurrentHashMap.newKeySet();
    private final Object lock = new Object();
    private String fingerprint;
    private Instant lastHeartbeat = Instant.now();

    OrderStream(JdbcTemplate jdbc, StaffIdentity identities) {
        this.jdbc = jdbc;
        this.identities = identities;
    }

    SseEmitter subscribe(StaffIdentity.SessionStamp stamp) {
        synchronized (lock) {
            if (subscribers.size() >= MAX_SUBSCRIBERS) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Live updates are at capacity");
            }
            if (subscribers.stream().filter(s -> s.stamp().email().equals(stamp.email())).count() >= MAX_PER_USER) {
                throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many live update connections");
            }
            // Establish the baseline before "ready" so any later change is signalled.
            if (fingerprint == null) fingerprint = currentFingerprint();
            var emitter = new SseEmitter(TIMEOUT.toMillis());
            var subscriber = new Subscriber(emitter, stamp);
            subscribers.add(subscriber);
            emitter.onCompletion(() -> subscribers.remove(subscriber));
            emitter.onTimeout(() -> { subscribers.remove(subscriber); emitter.complete(); });
            emitter.onError(error -> subscribers.remove(subscriber));
            send(subscriber, SseEmitter.event().name("ready").data("ready").reconnectTime(5000));
            return emitter;
        }
    }

    @Scheduled(fixedDelay = 3000, initialDelay = 3000)
    void poll() {
        synchronized (lock) {
            if (subscribers.isEmpty()) {
                fingerprint = null;
                return;
            }
            var stamps = subscribers.stream().map(Subscriber::stamp).collect(Collectors.toSet());
            var active = identities.activeSessions(stamps);
            for (var subscriber : Set.copyOf(subscribers)) {
                if (!active.contains(subscriber.stamp())) {
                    subscribers.remove(subscriber);
                    subscriber.emitter().complete();
                }
            }
            var current = currentFingerprint();
            boolean changed = !current.equals(fingerprint);
            fingerprint = current;
            if (changed) {
                for (var subscriber : Set.copyOf(subscribers)) {
                    send(subscriber, SseEmitter.event().name("orders-changed").data("changed"));
                }
                lastHeartbeat = Instant.now();
            } else if (Duration.between(lastHeartbeat, Instant.now()).compareTo(HEARTBEAT) >= 0) {
                for (var subscriber : Set.copyOf(subscribers)) send(subscriber, SseEmitter.event().comment("keepalive"));
                lastHeartbeat = Instant.now();
            }
        }
    }

    private String currentFingerprint() {
        // Covers rows changed within two minutes, tolerating commits whose updated_at (transaction start) is older
        // than the previous poll. Rows ageing out also change it, causing a harmless extra refresh.
        return jdbc.queryForObject("""
                select coalesce(md5(string_agg(id::text || ':' || version, ',' order by id)), '')
                from orders where updated_at > clock_timestamp() - interval '2 minutes'
                """, String.class);
    }

    private void send(Subscriber subscriber, SseEmitter.SseEventBuilder event) {
        try {
            subscriber.emitter().send(event);
        } catch (IOException | IllegalStateException exception) {
            subscribers.remove(subscriber);
            log.debug("event=order_stream_send_failed error={}", exception.getClass().getSimpleName());
        }
    }
}
