package com.store.reviews;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.store.audit.AuditWriter;
import com.store.catalog.ProductLookup;
import com.store.catalog.ProductMetrics;
import com.store.customer.CustomerIdentity;
import com.store.identity.StaffIdentity;
import com.store.ordering.PurchaseHistory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Verified-purchase product reviews. Only customers with a confirmed order containing the product may review it
 * (once per product); every review is hidden until ADMIN or MANAGER staff approve it.
 */
@Service
class ReviewService {
    enum Status { PENDING, APPROVED, REJECTED }
    enum Eligibility { SIGN_IN_REQUIRED, NOT_PURCHASED, CAN_REVIEW, ALREADY_REVIEWED }

    record StarCount(int stars, long count) {}
    record Summary(long count, String average, List<StarCount> distribution) {}
    record Review(UUID id, int rating, String title, String body, String authorName, Instant createdAt) {}
    record ProductReviews(Summary summary, List<Review> items, UUID nextCursor) {}
    record EligibilityView(Eligibility status, Status reviewStatus) {}
    record Submitted(UUID id, Status status) {}
    record QueueItem(UUID id, UUID productId, String productName, int rating, String title, String body,
                     String authorName, Status status, Instant createdAt) {}
    record QueuePage(List<QueueItem> items, UUID nextCursor) {}

    private static final Logger log = LoggerFactory.getLogger(ReviewService.class);
    private static final int PAGE = 10;
    private static final int QUEUE_PAGE = 50;
    private final JdbcTemplate jdbc;
    private final PurchaseHistory purchases;
    private final CustomerIdentity customers;
    private final ProductLookup products;
    private final StaffIdentity staff;
    private final AuditWriter audit;
    private final ProductMetrics metrics;

    ReviewService(JdbcTemplate jdbc, PurchaseHistory purchases, CustomerIdentity customers, ProductLookup products,
                  StaffIdentity staff, AuditWriter audit, ProductMetrics metrics) {
        this.jdbc = jdbc;
        this.purchases = purchases;
        this.customers = customers;
        this.products = products;
        this.staff = staff;
        this.audit = audit;
        this.metrics = metrics;
    }

    @Transactional(readOnly = true)
    ProductReviews approved(UUID productId, UUID after) {
        var rows = jdbc.query("""
                select id, rating, title, body, author_name, created_at from product_reviews
                where product_id = ? and status = 'APPROVED'
                  and (?::uuid is null or (created_at, id) < (select created_at, id from product_reviews where id = ?::uuid))
                order by created_at desc, id desc limit ?
                """, (rs, row) -> new Review(rs.getObject(1, UUID.class), rs.getInt(2), rs.getString(3),
                rs.getString(4), rs.getString(5), rs.getTimestamp(6).toInstant()),
                productId, after, after, PAGE + 1);
        var items = rows.size() > PAGE ? rows.subList(0, PAGE) : rows;
        return new ProductReviews(summary(productId), List.copyOf(items),
                rows.size() > PAGE ? items.getLast().id() : null);
    }

    private Summary summary(UUID productId) {
        var counts = new long[6];
        jdbc.query("""
                select rating, count(*) from product_reviews where product_id = ? and status = 'APPROVED' group by rating
                """, rs -> { counts[rs.getInt(1)] = rs.getLong(2); }, productId);
        long total = 0;
        long sum = 0;
        var distribution = new ArrayList<StarCount>();
        for (int stars = 5; stars >= 1; stars--) {
            total += counts[stars];
            sum += counts[stars] * stars;
            distribution.add(new StarCount(stars, counts[stars]));
        }
        var average = total == 0 ? null
                : BigDecimal.valueOf(sum).divide(BigDecimal.valueOf(total), 1, RoundingMode.HALF_UP).toPlainString();
        return new Summary(total, average, List.copyOf(distribution));
    }

    @Transactional(readOnly = true)
    EligibilityView eligibility(UUID customerId, UUID productId) {
        if (customerId == null) return new EligibilityView(Eligibility.SIGN_IN_REQUIRED, null);
        var existing = jdbc.query("select status from product_reviews where product_id = ? and customer_id = ?",
                (rs, row) -> Status.valueOf(rs.getString(1)), productId, customerId);
        if (!existing.isEmpty()) return new EligibilityView(Eligibility.ALREADY_REVIEWED, existing.getFirst());
        return purchases.hasConfirmedPurchase(customerId, productId)
                ? new EligibilityView(Eligibility.CAN_REVIEW, null)
                : new EligibilityView(Eligibility.NOT_PURCHASED, null);
    }

    @Transactional
    Submitted submit(UUID customerId, ReviewController.SubmitReview request) {
        if (!purchases.hasConfirmedPurchase(customerId, request.productId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Only customers with a confirmed order for this product can review it");
        }
        var id = UUID.randomUUID();
        try {
            jdbc.update("""
                    insert into product_reviews (id, product_id, customer_id, author_name, rating, title, body)
                    values (?, ?, ?, ?, ?, ?, ?)
                    """, id, request.productId(), customerId, customers.publicName(customerId), request.rating(),
                    request.title().trim(), request.body().trim());
        } catch (DuplicateKeyException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "You have already reviewed this product");
        }
        log.info("event=review_submitted review_id={} product_id={} rating={}", id, request.productId(), request.rating());
        return new Submitted(id, Status.PENDING);
    }

    @Transactional(readOnly = true)
    QueuePage queue(Status status, UUID after) {
        var rows = jdbc.query("""
                select id, product_id, rating, title, body, author_name, status, created_at from product_reviews
                where status = ? and (?::uuid is null or (created_at, id) > (select created_at, id from product_reviews where id = ?::uuid))
                order by created_at, id limit ?
                """, (rs, row) -> new QueueItem(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), null,
                rs.getInt(3), rs.getString(4), rs.getString(5), rs.getString(6), Status.valueOf(rs.getString(7)),
                rs.getTimestamp(8).toInstant()), status.name(), after, after, QUEUE_PAGE + 1);
        var page = rows.size() > QUEUE_PAGE ? rows.subList(0, QUEUE_PAGE) : rows;
        var names = products.names(page.stream().map(QueueItem::productId).distinct().toList());
        var items = page.stream().map(item -> new QueueItem(item.id(), item.productId(),
                names.getOrDefault(item.productId(), "Unknown product"), item.rating(), item.title(), item.body(),
                item.authorName(), item.status(), item.createdAt())).toList();
        return new QueuePage(items, rows.size() > QUEUE_PAGE ? page.getLast().id() : null);
    }

    @Transactional
    void moderate(UUID reviewId, Status decision, Authentication authentication) {
        if (decision == Status.PENDING) throw new IllegalArgumentException("Decision must be APPROVED or REJECTED");
        var actor = staff.actor(authentication);
        var product = jdbc.query("""
                update product_reviews set status = ?, moderated_at = now(), moderated_by = ?
                where id = ? and status = 'PENDING' returning product_id
                """, (rs, row) -> rs.getObject(1, UUID.class), decision.name(), actor.id(), reviewId);
        if (product.isEmpty()) {
            var exists = jdbc.queryForObject("select exists (select 1 from product_reviews where id = ?)",
                    Boolean.class, reviewId);
            throw Boolean.TRUE.equals(exists)
                    ? new ResponseStatusException(HttpStatus.CONFLICT, "This review was already moderated")
                    : new ResponseStatusException(HttpStatus.NOT_FOUND, "Review not found");
        }
        audit.reviewModerated(actor.id(), actor.role(), reviewId, product.getFirst(), decision.name());
        if (decision == Status.APPROVED) publishRating(product.getFirst());
        log.info("event=review_moderated review_id={} decision={} actor_id={}", reviewId, decision, actor.id());
    }

    /** Pushes the approved-review average to the catalog (used for listing ratings, filters and sorting). */
    private void publishRating(UUID productId) {
        jdbc.query("""
                select round(avg(rating)::numeric, 1), count(*) from product_reviews where product_id = ? and status = 'APPROVED'
                """, rs -> { metrics.recordRating(productId, rs.getBigDecimal(1), rs.getLong(2)); }, productId);
    }

    /** Re-syncs catalog ratings for every reviewed product on startup (e.g. after restoring a backup). */
    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    @Transactional
    public void syncRatings() {
        jdbc.queryForList("select distinct product_id from product_reviews where status = 'APPROVED'", UUID.class)
                .forEach(this::publishRating);
    }
}
