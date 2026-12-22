package com.store.ordering;

import java.math.BigDecimal;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import com.store.audit.AuditWriter;
import com.store.common.PhoneNumbers;
import com.store.cart.CheckoutCart;
import com.store.cart.CartQuote;
import com.store.catalog.RetailCatalog;
import com.store.identity.StaffIdentity;
import com.store.inventory.InventoryService;
import com.store.whatsapp.WhatsAppLinks;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class OrderService {
    enum Status { AWAITING_PAYMENT_LINK, PAYMENT_LINK_SENT, ORDER_CONFIRMED, CANCELLED }
    record Receipt(UUID id, String orderNumber, Status status, Instant reservationExpiresAt) {}
    record Item(UUID productId, String sku, String name, long quantity, String unitPrice, String lineTotal) {}
    record Order(UUID id, String orderNumber, Status status, UUID assignedUserId,
                 String customerName, String customerPhone, String customerEmail, String address, String notes,
                 String total, String paymentLinkUrl, Instant createdAt, Instant reservationExpiresAt,
                 String cancellationReason, List<Item> items, String customerWhatsappUrl) {}
    record Summary(UUID id, String orderNumber, Status status, UUID assignedUserId, String total, Instant createdAt,
                   String customerName, String customerPhone) {}
    record Page(List<Summary> items, long total, String nextCursor) {}
    record Stats(long awaitingPaymentLink, long paymentLinkSent, long confirmed, long cancelled,
                 long confirmedToday, String revenueToday) {}
    record Assignee(UUID id, String displayName) {}
    record Capabilities(String role, boolean canAssignAndCancel, boolean canConfirm) {}
    record Reminder(UUID orderId, String orderNumber, Status status, Instant reminderAt, Instant reservationExpiresAt) {}
    record ReminderPage(List<Reminder> items, UUID nextCursor) {}
    record CustomerSummary(UUID id, String orderNumber, Status status, String total, Instant createdAt) {}
    record CustomerPage(List<CustomerSummary> items, UUID nextCursor) {}
    record CustomerOrder(UUID id, String orderNumber, Status status, String customerName, String customerPhone,
                         String customerEmail, String address, String notes, String total, Instant createdAt,
                         Instant reservationExpiresAt, List<Item> items) {}
    private record Locked(UUID id, Status status, UUID assignedUserId, String paymentLink, boolean expired) {}
    private record Expiring(UUID id, String status) {}
    private record PriceItem(UUID productId, String sku, String name, long quantity, BigDecimal unitPrice,
                             BigDecimal lineTotal) {}
    private static final BigDecimal MAX_MONEY = new BigDecimal("999999999.999");
    private final JdbcTemplate jdbc;
    private final CheckoutCart carts;
    private final RetailCatalog catalog;
    private final InventoryService inventory;
    private final AuditWriter audit;
    private final StaffIdentity identities;
    private final OrderProperties properties;
    private final WhatsAppLinks whatsappLinks;
    private final ApplicationEventPublisher events;

    OrderService(JdbcTemplate jdbc, CheckoutCart carts, RetailCatalog catalog, InventoryService inventory,
                 AuditWriter audit, StaffIdentity identities, OrderProperties properties, WhatsAppLinks whatsappLinks,
                 ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.carts = carts;
        this.catalog = catalog;
        this.inventory = inventory;
        this.audit = audit;
        this.identities = identities;
        this.properties = properties;
        this.whatsappLinks = whatsappLinks;
        this.events = events;
    }

    @Transactional
    Receipt checkout(UUID cartId, String token, UUID customerId, UUID key, OrderController.CheckoutRequest request) {
        var phone = PhoneNumbers.normalize(request.phone())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, PhoneNumbers.INVALID_MESSAGE));
        var address = DeliveryAddresses.text(request);
        var cart = carts.lock(cartId, token, customerId);
        var hash = requestHash(request, phone, address);
        var previous = jdbc.query("""
                select o.id, o.order_number, o.order_status, r.request_hash, o.reservation_expires_at
                from checkout_requests r join orders o on o.id = r.order_id
                where r.cart_id = ? and r.idempotency_key = ?
                """, (rs, row) -> new Previous(new Receipt(rs.getObject(1, UUID.class), rs.getString(2),
                Status.valueOf(rs.getString(3)), instant(rs.getTimestamp(5))), rs.getBytes(4)), cartId, key);
        if (!previous.isEmpty()) {
            if (!MessageDigest.isEqual(hash, previous.getFirst().hash())) {
                throw conflict("Idempotency key was already used with different checkout details");
            }
            return previous.getFirst().receipt();
        }
        if (!"ACTIVE".equals(cart.status())) throw conflict("Cart has already been checked out");
        if (cart.items().isEmpty()) throw conflict("Cart is empty");
        var priced = new ArrayList<PriceItem>();
        var total = BigDecimal.ZERO.setScale(3);
        for (var item : cart.items()) {
            var product = catalog.availableProduct(item.productId(), item.quantity())
                    .orElseThrow(() -> conflict("A product is no longer available"));
            var price = new BigDecimal(product.unitPrice());
            var line = price.multiply(BigDecimal.valueOf(item.quantity()));
            total = total.add(line);
            if (line.compareTo(MAX_MONEY) > 0 || total.compareTo(MAX_MONEY) > 0) {
                throw conflict("Order total exceeds the supported amount");
            }
            priced.add(new PriceItem(item.productId(), product.sku(), product.name(), item.quantity(), price, line));
        }
        var quote = CartQuote.fingerprint(priced.stream()
                .map(item -> new CartQuote.Item(item.productId(), item.sku(), item.name(),
                        item.quantity(), item.unitPrice().toPlainString()))
                .toList());
        if (total.compareTo(new BigDecimal(request.expectedTotal())) != 0 || !quote.equals(request.expectedQuote())) {
            throw conflict("Cart items or prices changed. Refresh your cart and review it before submitting.");
        }
        var id = UUID.randomUUID();
        var number = jdbc.queryForObject("select 'EL-' || nextval('order_number_sequence')::text", String.class);
        var email = blankToNull(request.email());
        if (email != null) email = email.toLowerCase(java.util.Locale.ROOT);
        var notes = request.notes() == null ? "" : request.notes().trim();
        jdbc.update("""
                insert into orders (id, order_number, cart_id, order_type, order_status, customer_name,
                    customer_phone, customer_email, address, notes, whatsapp_consent_at, subtotal, total, customer_id,
                    reservation_expires_at, delivery_address)
                values (?, ?, ?, 'RETAIL', 'AWAITING_PAYMENT_LINK', ?, ?, ?, ?, ?, now(), ?, ?, ?,
                    clock_timestamp() + (? * interval '1 second'), cast(? as jsonb))
                """, id, number, cartId, request.name().trim(), phone, email,
                address, notes, total, total, cart.customerId(),
                properties.awaitingLinkReservation().getSeconds(), deliveryJson(request.delivery()));
        for (var item : priced) {
            jdbc.update("""
                    insert into order_items
                        (id, order_id, product_id, sku_snapshot, name_snapshot, quantity, unit_price, line_total)
                    values (?, ?, ?, ?, ?, ?, ?, ?)
                    """, UUID.randomUUID(), id, item.productId(), item.sku(), item.name(), item.quantity(),
                    item.unitPrice(), item.lineTotal());
        }
        inventory.applyOrder(id, quantities(cart.items()), InventoryService.OrderAction.RESERVE, null);
        audit.orderChanged(null, null, id, "ORDER_CREATED", null, Status.AWAITING_PAYMENT_LINK.name());
        enqueueNotifications(id);
        jdbc.update("insert into checkout_requests (cart_id, idempotency_key, request_hash, order_id) values (?, ?, ?, ?)",
                cartId, key, hash, id);
        carts.complete(cartId);
        return receiptForOrder(id);
    }

    private record Previous(Receipt receipt, byte[] hash) {}

    @Transactional
    Receipt receipt(UUID cartId, String token, UUID customerId, UUID key) {
        carts.lock(cartId, token, customerId);
        return jdbc.query("""
                select o.id, o.order_number, o.order_status, o.reservation_expires_at from checkout_requests r
                join orders o on o.id = r.order_id where r.cart_id = ? and r.idempotency_key = ?
                """, (rs, row) -> new Receipt(rs.getObject(1, UUID.class), rs.getString(2),
                Status.valueOf(rs.getString(3)), instant(rs.getTimestamp(4))), cartId, key).stream().findFirst()
                .orElseThrow(OrderService::notFound);
    }

    private Receipt receiptForOrder(UUID id) {
        return jdbc.queryForObject("""
                select id, order_number, order_status, reservation_expires_at from orders where id = ?
                """, (rs, row) -> new Receipt(rs.getObject(1, UUID.class), rs.getString(2),
                Status.valueOf(rs.getString(3)), instant(rs.getTimestamp(4))), id);
    }

    @Transactional(readOnly = true)
    List<Summary> recent(Authentication authentication) {
        var actor = identities.actor(authentication);
        return jdbc.query("""
                select id, order_number, order_status, assigned_user_id, total, created_at, customer_name, customer_phone
                from orders
                where (? <> 'ASSOCIATE' or assigned_user_id = ? or
                      (assigned_user_id is null and order_status in ('AWAITING_PAYMENT_LINK', 'PAYMENT_LINK_SENT')))
                order by updated_at desc, id limit 15
                """, (rs, row) -> new Summary(rs.getObject(1, UUID.class), rs.getString(2),
                Status.valueOf(rs.getString(3)), rs.getObject(4, UUID.class),
                rs.getBigDecimal(5).toPlainString(), rs.getTimestamp(6).toInstant(), rs.getString(7), rs.getString(8)),
                actor.role(), actor.id());
    }

    /** Order counts by status plus today's confirmed revenue (Asia/Kuwait day), using the same visibility as list(). */
    @Transactional(readOnly = true)
    Stats stats(Authentication authentication) {
        var actor = identities.actor(authentication);
        return jdbc.queryForObject("""
                select count(*) filter (where order_status = 'AWAITING_PAYMENT_LINK'),
                       count(*) filter (where order_status = 'PAYMENT_LINK_SENT'),
                       count(*) filter (where order_status = 'ORDER_CONFIRMED'),
                       count(*) filter (where order_status = 'CANCELLED'),
                       count(*) filter (where order_status = 'ORDER_CONFIRMED' and confirmed_at >= %s),
                       coalesce(sum(total) filter (where order_status = 'ORDER_CONFIRMED' and confirmed_at >= %s), 0)
                from orders
                where (? <> 'ASSOCIATE' or assigned_user_id = ? or
                      (assigned_user_id is null and order_status in ('AWAITING_PAYMENT_LINK', 'PAYMENT_LINK_SENT')))
                """.formatted(KUWAIT_TODAY, KUWAIT_TODAY), (rs, row) -> new Stats(rs.getLong(1), rs.getLong(2),
                rs.getLong(3), rs.getLong(4), rs.getLong(5), rs.getBigDecimal(6).setScale(3).toPlainString()),
                actor.role(), actor.id());
    }

    private static final String KUWAIT_TODAY =
            "(date_trunc('day', now() at time zone 'Asia/Kuwait') at time zone 'Asia/Kuwait')";

    /** Staff order list, newest first: search (order number, name, phone digits, email), status filter, "mine". */
    @Transactional(readOnly = true)
    Page list(String search, OrderController.ListFilter filter, boolean mine, String after, Authentication authentication) {
        var actor = identities.actor(authentication);
        var offset = offset(after);
        var q = search == null ? "" : search.trim().toLowerCase(java.util.Locale.ROOT);
        if (q.length() > 100) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Search exceeds 100 characters");
        var digits = com.store.common.PhoneNumbers.asciiDigits(q).replaceAll("[^0-9]", "");
        var params = new org.springframework.jdbc.core.namedparam.MapSqlParameterSource("role", actor.role())
                .addValue("actor", actor.id()).addValue("q", q).addValue("digits", digits.length() >= 3 ? digits : "")
                .addValue("filter", filter.name()).addValue("mine", mine).addValue("offset", offset);
        var rows = new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc).query("""
                select id, order_number, order_status, assigned_user_id, total, created_at, customer_name, customer_phone,
                       count(*) over () as total_count
                from orders
                where (:role <> 'ASSOCIATE' or assigned_user_id = :actor or
                      (assigned_user_id is null and order_status in ('AWAITING_PAYMENT_LINK', 'PAYMENT_LINK_SENT')))
                  and (:filter = 'ALL' or (:filter = 'OPEN' and order_status in ('AWAITING_PAYMENT_LINK', 'PAYMENT_LINK_SENT'))
                       or order_status = :filter)
                  and (not :mine or assigned_user_id = :actor)
                  and (:q = '' or lower(order_number) = :q or lower(order_number) = 'el-' || :q
                       or position(:q in lower(customer_name)) > 0 or position(:q in lower(coalesce(customer_email, ''))) > 0
                       or (:digits <> '' and position(:digits in regexp_replace(customer_phone, '[^0-9]', '', 'g')) > 0))
                order by created_at desc, id
                limit 51 offset :offset
                """, params, (rs, row) -> java.util.Map.entry(new Summary(rs.getObject(1, UUID.class), rs.getString(2),
                Status.valueOf(rs.getString(3)), rs.getObject(4, UUID.class), rs.getBigDecimal(5).toPlainString(),
                rs.getTimestamp(6).toInstant(), rs.getString(7), rs.getString(8)), rs.getLong(9)));
        var more = rows.size() > 50;
        var items = rows.subList(0, more ? 50 : rows.size()).stream().map(java.util.Map.Entry::getKey).toList();
        return new Page(items, rows.isEmpty() ? 0 : rows.getFirst().getValue(), more ? Integer.toString(offset + 50) : null);
    }

    private static int offset(String after) {
        if (after == null || after.isBlank()) return 0;
        if (!after.matches("[0-9]{1,5}") || Integer.parseInt(after) > 10_000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid cursor");
        }
        return Integer.parseInt(after);
    }
    @Transactional(readOnly = true)
    ReminderPage reminders(UUID after, Authentication authentication) {
        var actor = identities.actor(authentication);
        var rows = jdbc.query("""
                select id, order_number, order_status,
                    case when order_status = 'AWAITING_PAYMENT_LINK' then created_at
                        else payment_link_sent_at +
                            floor(extract(epoch from (clock_timestamp() - payment_link_sent_at)) / 3600)
                                * interval '1 hour' end as reminder_at,
                    reservation_expires_at
                from orders
                where (?::uuid is null or id > ?::uuid)
                  and reservation_expires_at > clock_timestamp()
                  and (order_status = 'AWAITING_PAYMENT_LINK' or
                      (order_status = 'PAYMENT_LINK_SENT'
                          and payment_link_sent_at <= clock_timestamp() - interval '1 hour'))
                  and (? <> 'ASSOCIATE' or assigned_user_id = ? or assigned_user_id is null)
                order by id limit 51
                """, (rs, row) -> new Reminder(rs.getObject(1, UUID.class), rs.getString(2),
                Status.valueOf(rs.getString(3)), rs.getTimestamp(4).toInstant(),
                rs.getTimestamp(5).toInstant()), after, after, actor.role(), actor.id());
        var items = rows.size() > 50 ? rows.subList(0, 50) : rows;
        return new ReminderPage(List.copyOf(items), rows.size() > 50 ? items.getLast().orderId() : null);
    }

    @Transactional(readOnly = true)
    CustomerPage customerOrders(UUID customerId, UUID after) {
        var rows = jdbc.query("""
                select id, order_number, order_status, total, created_at from orders
                where customer_id = ? and (?::uuid is null or id > ?::uuid) order by id limit 51
                """, (rs, row) -> new CustomerSummary(rs.getObject(1, UUID.class), rs.getString(2),
                Status.valueOf(rs.getString(3)), rs.getBigDecimal(4).toPlainString(), rs.getTimestamp(5).toInstant()),
                customerId, after, after);
        var items = rows.size() > 50 ? rows.subList(0, 50) : rows;
        return new CustomerPage(List.copyOf(items), rows.size() > 50 ? items.getLast().id() : null);
    }

    @Transactional(readOnly = true)
    CustomerOrder customerOrder(UUID customerId, UUID id) {
        return jdbc.query("""
                select id, order_number, order_status, customer_name, customer_phone, customer_email, address,
                    notes, total, created_at, reservation_expires_at
                from orders where id = ? and customer_id = ?
                """, (rs, row) -> new CustomerOrder(rs.getObject(1, UUID.class), rs.getString(2),
                Status.valueOf(rs.getString(3)), rs.getString(4), rs.getString(5), rs.getString(6),
                rs.getString(7), rs.getString(8), rs.getBigDecimal(9).toPlainString(), rs.getTimestamp(10).toInstant(),
                instant(rs.getTimestamp(11)), items(id)), id, customerId).stream().findFirst()
                .orElseThrow(OrderService::notFound);
    }

    @Transactional(readOnly = true)
    Order detail(UUID id, Authentication authentication) {
        var actor = identities.actor(authentication);
        var order = find(id);
        requireAccess(order.status(), order.assignedUserId(), actor);
        return order;
    }

    @Transactional(readOnly = true)
    List<Assignee> assignees() {
        return jdbc.query("""
                select distinct u.id, u.display_name from users u join user_roles r on r.user_id = u.id
                where u.enabled and r.role_code in ('ADMIN', 'MANAGER', 'ASSOCIATE') order by u.display_name, u.id
                """, (rs, row) -> new Assignee(rs.getObject(1, UUID.class), rs.getString(2)));
    }

    @Transactional(readOnly = true)
    Capabilities capabilities(Authentication authentication) {
        var role = identities.actor(authentication).role();
        var privileged = !"ASSOCIATE".equals(role);
        return new Capabilities(role, privileged, privileged || properties.associateCanConfirmPayment());
    }

    @Transactional
    Order assign(UUID id, UUID userId, Authentication authentication) {
        var actor = identities.actor(authentication);
        var order = lock(id);
        rejectExpired(order);
        if (order.status() == Status.CANCELLED || order.status() == Status.ORDER_CONFIRMED) {
            throw conflict("Completed orders cannot be reassigned");
        }
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from users u join user_roles r on r.user_id = u.id
                    where u.id = ? and u.enabled and r.role_code in ('ADMIN', 'MANAGER', 'ASSOCIATE'))
                """, Boolean.class, userId))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Staff member is unavailable");
        }
        if (!userId.equals(order.assignedUserId())) {
            jdbc.update("update orders set assigned_user_id = ?, version = version + 1, updated_at = now() where id = ?",
                    userId, id);
            audit.orderAssignment(actor.id(), actor.role(), id, order.assignedUserId(), userId);
        }
        return find(id);
    }

    @Transactional
    Order paymentLink(UUID id, String value, Authentication authentication) {
        var actor = identities.actor(authentication);
        var order = lock(id);
        requireAccess(order.status(), order.assignedUserId(), actor);
        rejectExpired(order);
        if (order.status() != Status.AWAITING_PAYMENT_LINK) throw conflict("Payment link cannot be changed now");
        var url = value.trim();
        try {
            var uri = new URI(url);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Payment link must be a valid HTTPS URL");
            }
        } catch (URISyntaxException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Payment link must be a valid HTTPS URL", exception);
        }
        jdbc.update("update orders set payment_link_url = ?, version = version + 1, updated_at = now() where id = ?",
                url, id);
        audit.orderChanged(actor.id(), actor.role(), id, "ORDER_PAYMENT_LINK_UPDATED", order.status().name(),
                order.status().name());
        return find(id);
    }

    @Transactional
    Order transition(UUID id, Status target, Authentication authentication) {
        var actor = identities.actor(authentication);
        var order = lock(id);
        requireAccess(order.status(), order.assignedUserId(), actor);
        if (target == Status.ORDER_CONFIRMED && "ASSOCIATE".equals(actor.role())
                && !properties.associateCanConfirmPayment()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Associates cannot confirm payment");
        }
        if (target == order.status()) return find(id);
        if (order.status() != Status.AWAITING_PAYMENT_LINK && order.status() != Status.PAYMENT_LINK_SENT) {
            throw conflict("Order is already complete");
        }
        if (target != Status.CANCELLED) rejectExpired(order);
        if (target == Status.PAYMENT_LINK_SENT) {
            if (order.status() != Status.AWAITING_PAYMENT_LINK || order.paymentLink() == null) {
                throw conflict("A payment link must be recorded before marking it sent");
            }
        } else {
            var action = target == Status.ORDER_CONFIRMED
                    ? InventoryService.OrderAction.CONFIRM : InventoryService.OrderAction.RELEASE;
            inventory.applyOrder(id, itemQuantities(id), action, actor);
        }
        jdbc.update("""
                update orders set order_status = ?, updated_at = now(), version = version + 1,
                    confirmed_at = case when ? = 'ORDER_CONFIRMED' then now() else null end,
                    cancelled_at = case when ? = 'CANCELLED' then now() else null end,
                    cancellation_reason = case when ? = 'CANCELLED' then 'STAFF_CANCELLED' else null end,
                    payment_link_sent_at = case when ? = 'PAYMENT_LINK_SENT'
                        then clock_timestamp() else payment_link_sent_at end,
                    reservation_expires_at = case when ? = 'PAYMENT_LINK_SENT'
                        then clock_timestamp() + (? * interval '1 second') else null end
                where id = ?
                """, target.name(), target.name(), target.name(), target.name(),
                target.name(), target.name(), properties.sentLinkReservation().getSeconds(), id);
        if (target == Status.CANCELLED) cancelPendingNotifications(id);
        if (target == Status.ORDER_CONFIRMED) publishConfirmed(id);
        audit.orderChanged(actor.id(), actor.role(), id, "ORDER_STATUS_CHANGED", order.status().name(), target.name());
        return find(id);
    }

    @Transactional
    Order confirmAfterCancellation(UUID id, Authentication authentication) {
        var actor = identities.actor(authentication);
        var order = lock(id);
        requireAccess(order.status(), order.assignedUserId(), actor);
        if ("ASSOCIATE".equals(actor.role()) && !properties.associateCanConfirmPayment()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Associates cannot confirm payment");
        }
        if (order.status() == Status.ORDER_CONFIRMED) return find(id);
        if (order.status() != Status.CANCELLED) throw conflict("Order is not cancelled");
        inventory.applyOrder(id, itemQuantities(id), InventoryService.OrderAction.RECONFIRM, actor);
        jdbc.update("""
                update orders set order_status = 'ORDER_CONFIRMED', cancellation_reason = null,
                    cancelled_at = null, confirmed_at = now(), updated_at = now(), version = version + 1
                where id = ?
                """, id);
        audit.orderChanged(actor.id(), actor.role(), id, "ORDER_CONFIRMED_AFTER_CANCELLATION",
                Status.CANCELLED.name(), Status.ORDER_CONFIRMED.name());
        publishConfirmed(id);
        return find(id);
    }

    private void publishConfirmed(UUID id) {
        var header = jdbc.queryForObject("select order_number, confirmed_at, total from orders where id = ?",
                (rs, row) -> new Object[] { rs.getString(1), rs.getTimestamp(2).toInstant(), rs.getBigDecimal(3) }, id);
        var lines = jdbc.query("""
                select product_id, sku_snapshot, name_snapshot, quantity, unit_price, line_total
                from order_items where order_id = ? order by product_id
                """, (rs, row) -> new OrderConfirmed.Line(rs.getObject(1, UUID.class), rs.getString(2),
                rs.getString(3), rs.getLong(4), rs.getBigDecimal(5), rs.getBigDecimal(6)), id);
        events.publishEvent(new OrderConfirmed(id, (String) header[0], (Instant) header[1], (BigDecimal) header[2], lines));
    }

    private Locked lock(UUID id) {
        var order = jdbc.query("""
                select id, order_status, assigned_user_id, payment_link_url from orders where id = ? for update
                """,
                (rs, row) -> new Locked(rs.getObject(1, UUID.class), Status.valueOf(rs.getString(2)),
                        rs.getObject(3, UUID.class), rs.getString(4), false), id).stream().findFirst()
                .orElseThrow(OrderService::notFound);
        var expired = Boolean.TRUE.equals(jdbc.queryForObject("""
                select coalesce(reservation_expires_at <= clock_timestamp(), false) from orders where id = ?
                """, Boolean.class, id));
        return new Locked(order.id(), order.status(), order.assignedUserId(), order.paymentLink(), expired);
    }

    private Order find(UUID id) {
        var rows = jdbc.query("""
                select id, order_number, order_status, assigned_user_id, customer_name, customer_phone,
                    customer_email, address, notes, total, payment_link_url, created_at, reservation_expires_at,
                    cancellation_reason
                from orders where id = ?
                """, (rs, row) -> new Order(rs.getObject(1, UUID.class), rs.getString(2),
                Status.valueOf(rs.getString(3)), rs.getObject(4, UUID.class), rs.getString(5), rs.getString(6),
                rs.getString(7), rs.getString(8), rs.getString(9), rs.getBigDecimal(10).toPlainString(),
                rs.getString(11), rs.getTimestamp(12).toInstant(), instant(rs.getTimestamp(13)),
                rs.getString(14), items(id), whatsappLink(rs.getString(2), rs.getString(6), rs.getString(11))), id);
        return rows.stream().findFirst().orElseThrow(OrderService::notFound);
    }

    private String whatsappLink(String orderNumber, String phone, String paymentLink) {
        var text = paymentLink == null ? "Regarding your order " + orderNumber
                : "Payment link for order " + orderNumber + ": " + paymentLink;
        return whatsappLinks.chat(phone, text).orElse(null);
    }

    private List<Item> items(UUID id) {
        return jdbc.query("""
                select product_id, sku_snapshot, name_snapshot, quantity, unit_price, line_total
                from order_items where order_id = ? order by product_id
                """, (rs, row) -> new Item(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                rs.getLong(4), rs.getBigDecimal(5).toPlainString(), rs.getBigDecimal(6).toPlainString()), id);
    }

    private List<InventoryService.OrderQuantity> itemQuantities(UUID id) {
        return items(id).stream().map(item -> new InventoryService.OrderQuantity(item.productId(), item.quantity())).toList();
    }

    private static List<InventoryService.OrderQuantity> quantities(List<CheckoutCart.Item> items) {
        return items.stream().map(item -> new InventoryService.OrderQuantity(item.productId(), item.quantity())).toList();
    }

    private void enqueueNotifications(UUID orderId) {
        for (var recipient : List.of("CUSTOMER", "STAFF")) {
            jdbc.update("""
                    insert into notification_outbox
                        (id, order_id, recipient_kind, destination_config_ref, customer_phone, event_type, payload, deduplication_key)
                    select ?, o.id, ?, case when ? = 'STAFF' then 'STAFF_WHATSAPP_NUMBER' else null end,
                        case when ? = 'CUSTOMER' then o.customer_phone else null end, 'ORDER_CREATED',
                        jsonb_build_object('orderNumber', o.order_number, 'customerName', o.customer_name,
                            'customerPhone', o.customer_phone, 'address', o.address, 'notes', o.notes,
                            'total', o.total::text, 'currency', 'KWD', 'items',
                            (select jsonb_agg(jsonb_build_object('sku', i.sku_snapshot, 'name', i.name_snapshot,
                                'quantity', i.quantity, 'unitPrice', i.unit_price::text, 'lineTotal', i.line_total::text)
                                order by i.product_id) from order_items i where i.order_id = o.id)),
                        'ORDER_CREATED:' || o.id::text || ':' || ?
                    from orders o where o.id = ?
                    """, UUID.randomUUID(), recipient, recipient, recipient, recipient, orderId);
        }
    }

    @Transactional
    boolean expireOne() {
        var due = jdbc.query("""
                select id, order_status from orders
                where reservation_expires_at <= clock_timestamp()
                order by reservation_expires_at, id for update skip locked limit 1
                """, (rs, row) -> new Expiring(rs.getObject(1, UUID.class), rs.getString(2)));
        if (due.isEmpty()) return false;
        var id = due.getFirst().id();
        var status = due.getFirst().status();
        inventory.applyOrder(id, itemQuantities(id), InventoryService.OrderAction.RELEASE, null);
        jdbc.update("""
                update orders set order_status = 'CANCELLED', cancellation_reason = 'EXPIRED',
                    cancelled_at = now(), updated_at = now(),
                    reservation_expires_at = null, version = version + 1 where id = ?
                """, id);
        cancelPendingNotifications(id);
        audit.orderChanged(null, null, id, "ORDER_RESERVATION_EXPIRED", status, Status.CANCELLED.name());
        return true;
    }

    private void cancelPendingNotifications(UUID id) {
        jdbc.update("""
                update notification_outbox set sync_status = 'CANCELLED', updated_at = now()
                where order_id = ? and sync_status in ('PENDING', 'RETRY')
                """, id);
    }

    private static void rejectExpired(Locked order) {
        if (order.expired()) throw conflict("The reservation has expired; contact staff about any payment");
    }

    private static Instant instant(java.sql.Timestamp value) {
        return value == null ? null : value.toInstant();
    }

    private static void requireAccess(Status status, UUID assigned, StaffIdentity.Actor actor) {
        if ("ASSOCIATE".equals(actor.role()) && !actor.id().equals(assigned)
                && !(assigned == null && (status == Status.AWAITING_PAYMENT_LINK || status == Status.PAYMENT_LINK_SENT))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Order access denied");
        }
    }

    private static byte[] requestHash(OrderController.CheckoutRequest request, String phone, String address) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            for (var value : Arrays.asList(request.name().trim(), phone,
                    blankToNull(request.email()) == null ? "" : blankToNull(request.email()),
                    address, request.notes() == null ? "" : request.notes().trim(),
                    request.expectedTotal(), request.expectedQuote(), Boolean.toString(request.whatsappConsent()))) {
                var bytes = value.getBytes(StandardCharsets.UTF_8);
                digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
                digest.update(bytes);
            }
            return digest.digest();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static final tools.jackson.databind.json.JsonMapper JSON = tools.jackson.databind.json.JsonMapper.builder().build();

    private static String deliveryJson(OrderController.DeliveryAddress delivery) {
        return delivery == null ? null : JSON.writeValueAsString(delivery);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found");
    }
}
