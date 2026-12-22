package com.store.identity;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.cache.caffeine.CaffeineCache;
import org.springframework.context.ApplicationContext;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.jdbc.JdbcIndexedSessionRepository;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "EUROLINE_PG_TEST", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"server.servlet.session.cookie.secure=false", "store.catalog.popularity-initial-delay=PT1H"})
class PostgresIntegrationTests {
    @Autowired StaffService staff;
    @Autowired JdbcTemplate jdbc;
    @Autowired JdbcIndexedSessionRepository sessions;
    @Autowired TransactionTemplate transactions;
    @Autowired CacheManager cacheManager;
    @Autowired ApplicationContext context;
    @Autowired PasswordEncoder passwords;
    @LocalServerPort int port;

    @Test
    void migrationsStaffAuditAndSharedSessionRevocation() throws Exception {
        assertEquals(0, jdbc.queryForObject("select count(*) from users", Integer.class),
                "Integration tests require a dedicated empty database");
        var adminRequest = new StaffController.CreateStaffRequest("admin@example.test", "Admin",
                "admin-test-password", Set.of(StaffController.Role.ADMIN));
        staff.bootstrap(adminRequest);
        var admin = new TestingAuthenticationToken("admin@example.test", null, "ROLE_ADMIN");
        var adminId = staff.current(admin).id();
        assertThrows(ResponseStatusException.class, () -> staff.update(adminId,
                new StaffController.UpdateStaffRequest("Admin", false,
                        Set.of(StaffController.Role.ADMIN), null), admin));

        var manager = staff.create(new StaffController.CreateStaffRequest(
                "manager@example.test", "Manager", "manager-test-password",
                Set.of(StaffController.Role.MANAGER)), admin);
        var firstPage = staff.list(null, 1);
        assertEquals(1, firstPage.items().size());
        assertNotNull(firstPage.nextCursor());
        assertEquals(1, staff.list(firstPage.nextCursor(), 1).items().size());
        var client = login("manager@example.test", "manager-test-password");
        var adminClient = login("admin@example.test", "admin-test-password");
        assertEquals(403, get(client, "/api/admin/users/me").statusCode());
        var root = post(adminClient, "/api/admin/categories",
                "{\"slug\":\"laptops\",\"name\":\"Laptops\",\"sortOrder\":1,\"active\":true}");
        assertEquals(201, root.statusCode(), root.body());
        var rootId = JsonMapper.builder().build().readTree(root.body()).get("id").asText();
        var child = post(adminClient, "/api/admin/categories",
                "{\"parentId\":\"" + rootId + "\",\"slug\":\"gaming-laptops\","
                        + "\"name\":\"Gaming laptops\",\"sortOrder\":1,\"active\":true}");
        assertEquals(201, child.statusCode(), child.body());
        var childId = JsonMapper.builder().build().readTree(child.body()).get("id").asText();
        var cycle = put(adminClient, "/api/admin/categories/" + rootId,
                "{\"parentId\":\"" + childId + "\",\"slug\":\"laptops\","
                        + "\"name\":\"Laptops\",\"sortOrder\":1,\"active\":true}");
        assertEquals(409, cycle.statusCode(), cycle.body());
        assertEquals(403, post(client, "/api/admin/categories",
                "{\"slug\":\"invalid-access\",\"name\":\"Denied\",\"sortOrder\":0,\"active\":true}").statusCode());
        var anonymous = HttpClient.newHttpClient();
        assertEquals(2, JsonMapper.builder().build().readTree(get(anonymous, "/api/categories").body()).size());
        var productJson = "{\"categoryId\":\"" + childId + "\",\"sku\":\"LAP-1\",\"name\":\"Laptop\","
                + "\"description\":\"A laptop\",\"specifications\":\"16 GB\",\"active\":true,"
                + "\"storefrontChannel\":\"BOTH\",\"prices\":["
                + "{\"channel\":\"RETAIL\",\"minQuantity\":1,\"unitPrice\":\"123.450\"},"
                + "{\"channel\":\"RETAIL\",\"minQuantity\":2,\"unitPrice\":\"120.000\"},"
                + "{\"channel\":\"CORPORATE\",\"minQuantity\":1,\"unitPrice\":\"100.000\"}]}";
        assertEquals(403, post(client, "/api/admin/products", productJson).statusCode());
        var created = post(adminClient, "/api/admin/products", productJson);
        assertEquals(201, created.statusCode(), created.body());
        var mapper = JsonMapper.builder().build();
        var productId = mapper.readTree(created.body()).get("id").asText();
        var mappingsPath = "/api/admin/manager-sync/mappings";
        assertEquals(401, get(anonymous, mappingsPath).statusCode());
        assertEquals(403, get(client, mappingsPath).statusCode());
        var mappingPage = get(adminClient, mappingsPath);
        assertEquals(200, mappingPage.statusCode(), mappingPage.body());
        assertEquals(productId, mapper.readTree(mappingPage.body()).get("items").get(0).get("productId").asText());
        var managerKey = UUID.randomUUID().toString();
        var mapBody = "{\"managerItemKey\":\"" + managerKey
                + "\",\"expectedManagerItemKey\":null,\"reason\":\"Verified in test\"}";
        assertEquals(403, put(client, mappingsPath + "/" + productId, mapBody).statusCode());
        assertEquals(200, put(adminClient, mappingsPath + "/" + productId, mapBody).statusCode());
        assertEquals(200, put(adminClient, mappingsPath + "/" + productId, mapBody).statusCode());
        assertEquals(1, jdbc.queryForObject("""
                select count(*) from audit_logs where entity_id = ? and action = 'MANAGER_ITEM_MAPPING_CHANGED'
                """, Integer.class, UUID.fromString(productId)));
        var staleMapping = "{\"managerItemKey\":\"" + UUID.randomUUID()
                + "\",\"expectedManagerItemKey\":null,\"reason\":\"Stale edit\"}";
        assertEquals(409, put(adminClient, mappingsPath + "/" + productId, staleMapping).statusCode());
        var retail = mapper.readTree(get(anonymous, "/api/products?channel=RETAIL&categoryId=" + rootId).body())
                .get("items");
        assertEquals(1, retail.size());
        assertEquals(2, retail.get(0).get("prices").size());
        assertEquals("123.450", retail.get(0).get("prices").get(0).get("unitPrice").asText());
        var productCache = (CaffeineCache) cacheManager.getCache("catalog-products");
        assertNotNull(productCache);
        assertTrue(productCache.getNativeCache().estimatedSize() > 0);
        var listingResponse = get(anonymous, "/api/products?channel=RETAIL");
        var etag = listingResponse.headers().firstValue("ETag").orElseThrow();
        assertTrue(listingResponse.headers().firstValue("Cache-Control").orElseThrow().contains("must-revalidate"));
        assertEquals(304, anonymous.send(HttpRequest.newBuilder(uri("/api/products?channel=RETAIL"))
                .header("If-None-Match", etag).GET().build(), HttpResponse.BodyHandlers.ofString()).statusCode());
        var corporate = mapper.readTree(get(anonymous, "/api/products/" + productId + "?channel=CORPORATE").body());
        assertEquals(0, corporate.get("prices").size());
        assertFalse(retail.get(0).get("inStock").asBoolean());
        assertEquals(401, get(anonymous, "/api/admin/inventory").statusCode());
        assertEquals(200, get(client, "/api/admin/inventory").statusCode());
        assertEquals(403, post(anonymous, "/api/admin/inventory/" + productId + "/adjustments",
                "{\"delta\":2,\"reason\":\"delivery\"}").statusCode());
        var adjust = post(client, "/api/admin/inventory/" + productId + "/adjustments",
                "{\"delta\":5,\"reason\":\"delivery\"}");
        assertEquals(200, adjust.statusCode(), adjust.body());
        assertEquals(5, mapper.readTree(adjust.body()).get("available").asInt());
        var inStock = get(anonymous, "/api/products?channel=RETAIL");
        assertTrue(mapper.readTree(inStock.body()).get("items").get(0).get("inStock").asBoolean());
        assertNotEquals(etag, inStock.headers().firstValue("ETag").orElseThrow());
        assertEquals(409, post(client, "/api/admin/inventory/" + productId + "/adjustments",
                "{\"delta\":-6,\"reason\":\"correction\"}").statusCode());
        assertEquals(400, post(client, "/api/admin/inventory/" + productId + "/adjustments",
                "{\"delta\":0,\"reason\":\"correction\"}").statusCode());
        jdbc.update("update inventory set reserved_qty = 2 where product_id = ?", UUID.fromString(productId));
        assertEquals(409, post(client, "/api/admin/inventory/" + productId + "/adjustments",
                "{\"delta\":-4,\"reason\":\"correction\"}").statusCode());
        assertEquals(1, jdbc.queryForObject("select count(*) from inventory_ledger where product_id = ?",
                Integer.class, UUID.fromString(productId)));
        assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.update(
                "update inventory_ledger set reason = 'tampered' where product_id = ?", UUID.fromString(productId)));

        var guest = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        assertEquals(404, get(guest, "/api/carts/current").statusCode());
        var createdCart = post(guest, "/api/carts", "{}");
        assertEquals(201, createdCart.statusCode(), createdCart.body());
        var cartId = mapper.readTree(createdCart.body()).get("id").asText();
        assertEquals(cartId, mapper.readTree(post(guest, "/api/carts", "{}").body()).get("id").asText());
        var cartPath = "/api/carts/" + cartId + "/items/" + productId;
        var added = post(guest, cartPath, "{\"quantity\":1}");
        assertEquals(200, added.statusCode(), added.body());
        assertEquals("123.450", mapper.readTree(added.body()).get("total").asText());
        var addedAgain = post(guest, cartPath, "{\"quantity\":1}");
        assertEquals(200, addedAgain.statusCode());
        assertEquals("240.000", mapper.readTree(addedAgain.body()).get("total").asText());
        assertEquals(2, mapper.readTree(get(guest, "/api/carts/current").body()).get("items").get(0)
                .get("quantity").asInt());
        assertEquals(409, put(guest, cartPath, "{\"quantity\":4}").statusCode());
        var otherGuest = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        assertEquals(404, put(otherGuest, cartPath, "{\"quantity\":1}").statusCode());
        var inquiry = post(guest, "/api/corporate/inquiries",
                "{\"productId\":\"" + productId + "\",\"name\":\"Buyer\",\"phone\":\"+965 12345678\","
                        + "\"message\":\"Please quote\"}");
        assertEquals(201, inquiry.statusCode(), inquiry.body());
        verifyInquiryAbuseControls(guest, productId);
        assertEquals(200, get(client, "/api/admin/corporate/inquiries").statusCode());
        assertEquals(401, get(anonymous, "/api/admin/corporate/inquiries").statusCode());
        assertEquals(200, delete(guest, cartPath).statusCode());
        var corporateOnly = post(adminClient, "/api/admin/products",
                productJson.replace("LAP-1", "CORP-1").replace("\"BOTH\"", "\"CORPORATE\""));
        assertEquals(201, corporateOnly.statusCode(), corporateOnly.body());
        var corporateOnlyId = mapper.readTree(corporateOnly.body()).get("id").asText();
        assertEquals(404, post(guest, "/api/carts/" + cartId + "/items/" + corporateOnlyId,
                "{\"quantity\":1}").statusCode());
        assertEquals(0, mapper.readTree(get(anonymous,
                "/api/products/" + corporateOnlyId + "?channel=CORPORATE").body()).get("prices").size());
        var firstAdd = CompletableFuture.supplyAsync(() -> postUnchecked(guest, cartPath, "{\"quantity\":1}"));
        var secondAdd = CompletableFuture.supplyAsync(() -> postUnchecked(guest, cartPath, "{\"quantity\":1}"));
        assertEquals(200, firstAdd.join().statusCode());
        assertEquals(200, secondAdd.join().statusCode());
        assertEquals(2, mapper.readTree(get(guest, "/api/carts/current").body()).get("items").get(0)
                .get("quantity").asInt());
        assertEquals(200, delete(guest, cartPath).statusCode());
        var secondManager = login("manager@example.test", "manager-test-password");
        var adjustmentPath = "/api/admin/inventory/" + productId + "/adjustments";
        var firstAdjustment = CompletableFuture.supplyAsync(() ->
                postUnchecked(client, adjustmentPath, "{\"delta\":1,\"reason\":\"delivery\"}"));
        var secondAdjustment = CompletableFuture.supplyAsync(() ->
                postUnchecked(secondManager, adjustmentPath, "{\"delta\":1,\"reason\":\"delivery\"}"));
        assertEquals(200, firstAdjustment.join().statusCode());
        assertEquals(200, secondAdjustment.join().statusCode());
        assertEquals(7, jdbc.queryForObject("select on_hand_qty from inventory where product_id = ?",
                Long.class, UUID.fromString(productId)));
        assertEquals(3, jdbc.queryForObject("select count(*) from inventory_ledger where product_id = ?",
                Integer.class, UUID.fromString(productId)));
        verifyCheckout(adminClient, client, admin, manager.id(), productJson);
        assertEquals(200, get(adminClient, "/api/admin/products/" + productId).statusCode());
        var imageId = UUID.randomUUID();
        var imageKey = UUID.randomUUID() + ".webp";
        jdbc.update("insert into product_images (id, product_id, storage_key, alt_text) values (?, ?, ?, ?)",
                imageId, UUID.fromString(productId), imageKey, "Front view");
        var imagePath = "/api/admin/products/" + productId + "/images/" + imageId;
        assertEquals(403, put(client, imagePath + "/visibility", "{\"active\":false}").statusCode());
        assertEquals(204, put(adminClient, imagePath + "/visibility", "{\"active\":false}").statusCode());
        assertEquals(0, mapper.readTree(get(anonymous, "/api/products/" + productId).body()).get("images").size());
        assertFalse(mapper.readTree(get(adminClient, "/api/admin/products/" + productId).body())
                .get("images").get(0).get("active").asBoolean());
        assertEquals(404, get(anonymous, "/api/products/" + productId + "/images/" + imageId).statusCode());
        assertEquals(204, put(adminClient, imagePath + "/visibility", "{\"active\":true}").statusCode());
        assertTrue(mapper.readTree(get(anonymous, "/api/products/" + productId).body())
                .get("images").get(0).get("active").asBoolean());
        assertEquals(403, delete(client, imagePath).statusCode());
        assertEquals(202, delete(adminClient, imagePath).statusCode());
        assertEquals(0, mapper.readTree(get(adminClient, "/api/admin/products/" + productId).body())
                .get("images").size());
        assertEquals("PENDING", jdbc.queryForObject(
                "select status from image_deletion_jobs where storage_key = ?", String.class, imageKey));
        var secondProduct = post(adminClient, "/api/admin/products",
                productJson.replace("LAP-1", "LAP-2").replace("123.450", "321.000"));
        assertEquals(201, secondProduct.statusCode(), secondProduct.body());
        var secondProductId = mapper.readTree(secondProduct.body()).get("id").asText();
        assertEquals(409, put(adminClient, mappingsPath + "/" + secondProductId, mapBody).statusCode());
        var staleDelete = "{\"expectedManagerItemKey\":\"" + UUID.randomUUID() + "\",\"reason\":\"Correction\"}";
        assertEquals(409, delete(adminClient, mappingsPath + "/" + productId, staleDelete).statusCode());
        var deleteMapping = "{\"expectedManagerItemKey\":\"" + managerKey + "\",\"reason\":\"Correction\"}";
        assertEquals(403, delete(client, mappingsPath + "/" + productId, deleteMapping).statusCode());
        assertEquals(204, delete(adminClient, mappingsPath + "/" + productId, deleteMapping).statusCode());
        assertEquals(204, delete(adminClient, mappingsPath + "/" + productId, deleteMapping).statusCode());
        assertEquals(2, jdbc.queryForObject("""
                select count(*) from audit_logs where entity_id = ? and action = 'MANAGER_ITEM_MAPPING_CHANGED'
                """, Integer.class, UUID.fromString(productId)));
        var listing = mapper.readTree(get(anonymous, "/api/products?channel=RETAIL").body()).get("items");
        assertEquals(2, listing.size());
        var listedPrices = Set.of(listing.get(0).get("prices").get(0).get("unitPrice").asText(),
                listing.get(1).get("prices").get(0).get("unitPrice").asText());
        assertEquals(Set.of("123.450", "321.000"), listedPrices);
        assertEquals(400, post(adminClient, "/api/admin/products",
                productJson.replace("123.450", "123.45")).statusCode());
        assertEquals(400, post(adminClient, "/api/admin/products",
                productJson.replace("\"channel\":\"CORPORATE\"", "\"channel\":\"RETAIL\"")).statusCode());
        var changedProductJson = productJson.replace("123.450", "123.451");
        var updateJson = changedProductJson.substring(0, changedProductJson.length() - 1) + ",\"version\":0}";
        assertEquals(200, put(adminClient, "/api/admin/products/" + productId, updateJson).statusCode());
        var updated = mapper.readTree(get(anonymous, "/api/products/" + productId).body());
        assertEquals("123.451", updated.get("prices").get(0).get("unitPrice").asText());
        assertEquals(200, anonymous.send(HttpRequest.newBuilder(uri("/api/products?channel=RETAIL"))
                .header("If-None-Match", etag).GET().build(), HttpResponse.BodyHandlers.ofString()).statusCode());
        assertEquals(409, put(adminClient, "/api/admin/products/" + productId, updateJson).statusCode());
        assertEquals(200, post(guest, cartPath, "{\"quantity\":1}").statusCode());
        verifyCustomerAccounts(adminClient, client, productJson);
        verifyLastItemContentionAndNotifications(adminClient, client, productJson);
        verifyDiscovery(adminClient, productJson);
        // Emails are case-insensitive: raw SQL with capitals is stored lower-case, and login ignores case and spaces.
        var caseId = UUID.randomUUID();
        jdbc.update("insert into users (id, email, password_hash, display_name) values (?, ?, 'x', 'Case Test')",
                caseId, "  Case.Test@EuroLine.Local ");
        assertEquals("case.test@euroline.local", jdbc.queryForObject("select email from users where id = ?",
                String.class, caseId));
        jdbc.update("delete from users where id = ?", caseId);
        assertNotNull(login(" Admin@Example.TEST ", "admin-test-password"));
        var hideRoot = put(adminClient, "/api/admin/categories/" + rootId,
                "{\"slug\":\"laptops\",\"name\":\"Laptops\",\"sortOrder\":1,\"active\":false}");
        assertEquals(200, hideRoot.statusCode(), hideRoot.body());
        assertEquals(0, JsonMapper.builder().build().readTree(get(anonymous, "/api/categories").body()).size());
        assertEquals(404, get(anonymous, "/api/products/" + productId).statusCode());
        assertEquals(0, mapper.readTree(get(anonymous, "/api/products").body()).get("items").size());
        var unavailableCart = get(guest, "/api/carts/current");
        assertEquals(200, unavailableCart.statusCode(), unavailableCart.body());
        assertFalse(mapper.readTree(unavailableCart.body()).get("items").get(0).get("purchasable").asBoolean());
        assertEquals(200, delete(guest, cartPath).statusCode());

        var secondInstance = new JdbcIndexedSessionRepository(jdbc, transactions);
        secondInstance.afterPropertiesSet();
        try {
            var shared = secondInstance.findByIndexNameAndIndexValue(
                    FindByIndexNameSessionRepository.PRINCIPAL_NAME_INDEX_NAME, manager.email());
            assertEquals(2, shared.size());
            assertNotNull(sessions.findById(shared.keySet().iterator().next()));

            var changed = put(adminClient, "/api/admin/users/" + manager.id(),
                    "{\"displayName\":\"Updated\",\"enabled\":false,\"roles\":[\"ASSOCIATE\"]}");
            assertEquals(200, changed.statusCode(), changed.body());
            assertFalse(JsonMapper.builder().build().readTree(changed.body()).get("enabled").asBoolean());
            assertTrue(secondInstance.findByIndexNameAndIndexValue(
                    FindByIndexNameSessionRepository.PRINCIPAL_NAME_INDEX_NAME, manager.email()).isEmpty());
            assertEquals(401, get(client, "/api/admin/users/me").statusCode());
        } finally {
            secondInstance.destroy();
        }

        var selfEdit = put(adminClient, "/api/admin/users/" + adminId,
                "{\"displayName\":\"Admin updated\",\"enabled\":true,\"roles\":[\"ADMIN\"]}");
        assertEquals(200, selfEdit.statusCode(), selfEdit.body());
        assertEquals(401, get(adminClient, "/api/admin/users/me").statusCode());

        assertEquals(1, jdbc.queryForObject(
                "select count(*) from audit_logs where entity_id = ? and action = 'STAFF_UPDATED'",
                Integer.class, manager.id()));
        assertThrows(org.springframework.dao.DataAccessException.class,
                () -> jdbc.update("update audit_logs set action = 'TAMPERED' where entity_id = ?", manager.id()));
    }

    private void verifyLastItemContentionAndNotifications(HttpClient adminClient, HttpClient managerClient,
                                                          String productJson) throws Exception {
        var mapper = JsonMapper.builder().build();
        var created = post(adminClient, "/api/admin/products", productJson.replace("LAP-1", "LAST-1"));
        assertEquals(201, created.statusCode(), created.body());
        var productId = mapper.readTree(created.body()).get("id").asText();
        assertEquals(200, post(managerClient, "/api/admin/inventory/" + productId + "/adjustments",
                "{\"delta\":1,\"reason\":\"last item\"}").statusCode());

        var stream = adminClient.sendAsync(HttpRequest.newBuilder(uri("/api/admin/orders/stream"))
                .header("Accept", "text/event-stream").GET().build(), HttpResponse.BodyHandlers.ofLines());
        var lines = stream.get(10, java.util.concurrent.TimeUnit.SECONDS);
        assertEquals(200, lines.statusCode());
        var events = new java.util.concurrent.LinkedBlockingQueue<String>();
        var reader = CompletableFuture.runAsync(() -> lines.body().filter(line -> line.startsWith("event:"))
                .forEach(events::add));
        assertEquals("event:ready", events.poll(10, java.util.concurrent.TimeUnit.SECONDS));
        assertEquals(401, HttpClient.newHttpClient().send(HttpRequest.newBuilder(uri("/api/admin/orders/stream"))
                .GET().build(), HttpResponse.BodyHandlers.discarding()).statusCode());

        int buyers = 8;
        jdbc.update("delete from checkout_rate_limits");
        var clients = new java.util.ArrayList<HttpClient>();
        var carts = new java.util.ArrayList<String>();
        for (int i = 0; i < buyers; i++) {
            var buyer = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
            var cart = mapper.readTree(post(buyer, "/api/carts", "{}").body()).get("id").asText();
            assertEquals(200, put(buyer, "/api/carts/" + cart + "/items/" + productId, "{\"quantity\":1}").statusCode());
            clients.add(buyer);
            carts.add(cart);
        }
        var cartView = mapper.readTree(get(clients.getFirst(), "/api/carts/current").body());
        var body = "{\"name\":\"Buyer\",\"phone\":\"+96512345678\",\"address\":\"Kuwait City\",\"notes\":\"\","
                + "\"expectedTotal\":\"" + cartView.get("total").asText() + "\",\"expectedQuote\":\""
                + cartView.get("quote").asText() + "\",\"whatsappConsent\":true}";
        var start = new java.util.concurrent.CountDownLatch(1);
        var attempts = IntStream.range(0, buyers).mapToObj(i -> CompletableFuture.supplyAsync(() -> {
            try { start.await(); } catch (InterruptedException e) { throw new CompletionException(e); }
            return checkoutUnchecked(clients.get(i), carts.get(i), UUID.randomUUID().toString(), body);
        })).toList();
        start.countDown();
        var statuses = attempts.stream().map(CompletableFuture::join).map(HttpResponse::statusCode).toList();
        assertEquals(1, statuses.stream().filter(status -> status == 200).count(), statuses.toString());
        assertEquals(buyers - 1, statuses.stream().filter(status -> status == 409).count(), statuses.toString());
        var product = UUID.fromString(productId);
        assertEquals(1L, jdbc.queryForObject("select on_hand_qty from inventory where product_id = ?", Long.class, product));
        assertEquals(1L, jdbc.queryForObject("select reserved_qty from inventory where product_id = ?", Long.class, product));
        assertEquals(1, jdbc.queryForObject("select count(*) from order_items where product_id = ?", Integer.class, product));
        assertEquals(1, jdbc.queryForObject("""
                select count(*) from inventory_ledger where product_id = ? and action = 'RESERVE'
                """, Integer.class, product));
        assertEquals("event:orders-changed", events.poll(15, java.util.concurrent.TimeUnit.SECONDS));
        reader.cancel(true);

        var orderId = jdbc.queryForObject("select order_id from order_items where product_id = ?", UUID.class, product);
        var dispatcher = context.getBean(Class.forName("com.store.ordering.NotificationDispatcher"));
        var sent = new java.util.concurrent.CopyOnWriteArrayList<com.store.whatsapp.NotificationProvider.OutboundMessage>();
        var stub = new com.store.whatsapp.NotificationProvider() {
            public boolean enabled() { return true; }
            public SendResult send(OutboundMessage message) {
                sent.add(message);
                return message.template() == Template.ORDER_CREATED_CUSTOMER
                        ? new SendResult.Accepted("wamid.test")
                        : new SendResult.Rejected("rate limited", true);
            }
        };
        for (int i = 0; i < 30 && jdbc.queryForObject("""
                select count(*) from notification_outbox where order_id = ? and sync_status = 'PENDING'
                """, Integer.class, orderId) > 0; i++) {
            ReflectionTestUtils.invokeMethod(dispatcher, "dispatchWith", stub);
        }
        assertEquals("DELIVERED", jdbc.queryForObject("""
                select sync_status from notification_outbox where order_id = ? and recipient_kind = 'CUSTOMER'
                """, String.class, orderId));
        assertEquals("wamid.test", jdbc.queryForObject("""
                select provider_message_id from notification_outbox where order_id = ? and recipient_kind = 'CUSTOMER'
                """, String.class, orderId));
        assertEquals("RETRY", jdbc.queryForObject("""
                select sync_status || ':' || attempts || ':' || (next_retry_at > now()) from notification_outbox
                where order_id = ? and recipient_kind = 'STAFF'
                """, String.class, orderId).split(":")[0]);
        assertTrue(sent.stream().noneMatch(message -> jdbc.queryForObject("""
                select o.order_status = 'CANCELLED' from notification_outbox n join orders o on o.id = n.order_id
                where n.deduplication_key = ?
                """, Boolean.class, message.idempotencyKey())), "Cancelled orders must not be notified");
        int before = sent.size();
        ReflectionTestUtils.invokeMethod(dispatcher, "dispatchWith", stub);
        assertTrue(sent.stream().skip(before).noneMatch(message -> message.idempotencyKey().startsWith(
                "ORDER_CREATED:" + orderId)), "Delivered or backing-off notifications must not be resent");
        jdbc.update("""
                update notification_outbox set sync_status = 'IN_PROGRESS', lease_owner = 'crashed',
                    lease_until = now() - interval '1 minute' where order_id = ? and recipient_kind = 'STAFF'
                """, orderId);
        ReflectionTestUtils.invokeMethod(dispatcher, "dispatchWith", stub);
        assertEquals("UNCERTAIN", jdbc.queryForObject("""
                select sync_status from notification_outbox where order_id = ? and recipient_kind = 'STAFF'
                """, String.class, orderId));
    }

    private HttpResponse<String> get(HttpClient client, String path) throws Exception {
        return client.send(HttpRequest.newBuilder(uri(path)).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private void verifyInquiryAbuseControls(HttpClient guest, String productId) throws Exception {
        var path = "/api/corporate/inquiries";
        jdbc.update("delete from corporate_inquiry_rate_limits where client_address = '127.0.0.1'::inet");
        var duplicate = "{\"productId\":\"" + productId
                + "\",\"name\":\" BUYER \",\"phone\":\"+96512345678\",\"message\":\"PLEASE   QUOTE\"}";
        assertEquals(409, post(guest, path, duplicate).statusCode());
        var trapped = "{\"productId\":\"" + productId
                + "\",\"name\":\"Buyer\",\"phone\":\"+96512345678\",\"message\":\"Other\","
                + "\"website\":\"https://spam.invalid\"}";
        assertEquals(400, post(guest, path, trapped).statusCode());
        assertEquals(400, post(guest, path, "{}").statusCode());

        jdbc.update("update corporate_inquiry_deduplication set expires_at = now() - interval '1 second'");
        assertEquals(201, post(guest, path, duplicate).statusCode());
        assertEquals(201, post(guest, path, inquiryBody(productId, "Fifth")).statusCode());
        var challenged = post(guest, path, inquiryBody(productId, "Sixth"));
        assertEquals(428, challenged.statusCode(), challenged.body());
        var challenge = JsonMapper.builder().build().readTree(challenged.body());
        var challengeId = UUID.fromString(challenge.get("challengeId").asText());
        assertTrue(challenge.get("challengeImage").asText().length() > 100);
        var testHash = java.security.MessageDigest.getInstance("SHA-256").digest(
                (challengeId + ":ABC23").getBytes(StandardCharsets.UTF_8));
        jdbc.update("update corporate_inquiry_challenges set answer_hash = ? where id = ?", testHash, challengeId);
        var solved = inquiryBody(productId, "Sixth");
        solved = solved.substring(0, solved.length() - 1) + ",\"challengeId\":\"" + challengeId
                + "\",\"challengeAnswer\":\"abc23\"}";
        assertEquals(201, post(guest, path, solved).statusCode());
        assertEquals(428, post(guest, path, solved).statusCode());
        assertEquals(428, post(guest, path, inquiryBody(productId, "Ninth")).statusCode());
        assertEquals(428, post(guest, path, inquiryBody(productId, "Tenth")).statusCode());
        var blocked = post(guest, path, inquiryBody(productId, "Blocked"));
        assertEquals(429, blocked.statusCode(), blocked.body());
        assertTrue(Long.parseLong(blocked.headers().firstValue("Retry-After").orElseThrow()) > 0);
        assertEquals(4, jdbc.queryForObject("select count(*) from corporate_inquiries where product_id = ?",
                Integer.class, UUID.fromString(productId)));
        jdbc.update("""
                update corporate_inquiry_rate_limits
                set attempts = array[now() - interval '6 minutes']
                where client_address = '127.0.0.1'::inet
                """);
        assertEquals(201, post(guest, path, inquiryBody(productId, "After window")).statusCode());
        jdbc.update("""
                update corporate_inquiry_rate_limits
                set attempts = array[now(), now(), now(), now(), now()]
                where client_address = '127.0.0.1'::inet
                """);
        for (var condition : new String[] { "wrong", "expired", "other-ip" }) {
            var id = UUID.randomUUID();
            var hash = java.security.MessageDigest.getInstance("SHA-256").digest(
                    (id + ":ABC23").getBytes(StandardCharsets.UTF_8));
            jdbc.update("""
                    insert into corporate_inquiry_challenges (id, client_address, answer_hash, expires_at)
                    values (?, ?::inet, ?, now() + (? * interval '1 minute'))
                    """, id, condition.equals("other-ip") ? "127.0.0.2" : "127.0.0.1", hash,
                    condition.equals("expired") ? -1 : 3);
            var body = inquiryBody(productId, condition);
            body = body.substring(0, body.length() - 1) + ",\"challengeId\":\"" + id
                    + "\",\"challengeAnswer\":\"" + (condition.equals("wrong") ? "ZZZZZ" : "ABC23") + "\"}";
            assertEquals(428, post(guest, path, body).statusCode(), condition);
        }
        jdbc.update("delete from corporate_inquiry_rate_limits where client_address = '127.0.0.1'::inet");
        var first = CompletableFuture.supplyAsync(() -> postUnchecked(guest, path, inquiryBody(productId, "Concurrent")));
        var second = CompletableFuture.supplyAsync(() -> postUnchecked(guest, path, inquiryBody(productId, "Concurrent")));
        assertEquals(Set.of(201, 409), Set.of(first.join().statusCode(), second.join().statusCode()));

        jdbc.update("delete from corporate_inquiry_rate_limits where client_address = '127.0.0.1'::inet");
        var concurrent = IntStream.range(0, 12).mapToObj(index -> CompletableFuture.supplyAsync(() ->
                postUnchecked(guest, path, inquiryBody(productId, "Concurrent unique " + index)))).toList();
        var statuses = concurrent.stream().map(result -> result.join().statusCode()).toList();
        assertEquals(5, statuses.stream().filter(status -> status == 201).count());
        assertEquals(5, statuses.stream().filter(status -> status == 428).count());
        assertEquals(2, statuses.stream().filter(status -> status == 429).count());
    }

    private String inquiryBody(String productId, String message) {
        return "{\"productId\":\"" + productId
                + "\",\"name\":\"Buyer\",\"phone\":\"+96512345678\",\"message\":\"" + message + "\"}";
    }

    private void verifyCheckout(HttpClient adminClient, HttpClient managerClient,
                                TestingAuthenticationToken admin, UUID managerId, String productJson) throws Exception {
        var mapper = JsonMapper.builder().build();
        var firstJson = productJson.replace("LAP-1", "ORDER-1");
        var secondJson = productJson.replace("LAP-1", "ORDER-2");
        var firstProduct = post(adminClient, "/api/admin/products", firstJson);
        var secondProduct = post(adminClient, "/api/admin/products", secondJson);
        assertEquals(201, firstProduct.statusCode(), firstProduct.body());
        assertEquals(201, secondProduct.statusCode(), secondProduct.body());
        var firstId = mapper.readTree(firstProduct.body()).get("id").asText();
        var secondId = mapper.readTree(secondProduct.body()).get("id").asText();
        assertEquals(200, post(managerClient, "/api/admin/inventory/" + firstId + "/adjustments",
                "{\"delta\":1,\"reason\":\"test stock\"}").statusCode());
        assertEquals(200, post(managerClient, "/api/admin/inventory/" + secondId + "/adjustments",
                "{\"delta\":1,\"reason\":\"test stock\"}").statusCode());
        var guest1 = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        var guest2 = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        var cart1 = mapper.readTree(post(guest1, "/api/carts", "{}").body()).get("id").asText();
        var cart2 = mapper.readTree(post(guest2, "/api/carts", "{}").body()).get("id").asText();
        assertEquals(200, put(guest1, "/api/carts/" + cart1 + "/items/" + firstId, "{\"quantity\":1}").statusCode());
        assertEquals(200, put(guest2, "/api/carts/" + cart2 + "/items/" + firstId, "{\"quantity\":1}").statusCode());
        var quote = mapper.readTree(get(guest1, "/api/carts/current").body()).get("quote").asText();
        var initialBody = "{\"name\":\"Buyer\",\"phone\":\"+96512345678\",\"address\":\"Kuwait City\","
                + "\"notes\":\"Call first\",\"expectedTotal\":\"123.450\",\"expectedQuote\":\"" + quote
                + "\",\"whatsappConsent\":true}";
        var key1 = UUID.randomUUID().toString();
        var key2 = UUID.randomUUID().toString();
        assertEquals(400, checkout(guest1, cart1, key1, initialBody.replace("true", "false")).statusCode());
        assertEquals(400, checkout(guest1, cart1, key1,
                initialBody.replace("Kuwait City", " ")).statusCode());
        assertEquals(409, checkout(guest1, cart1, key1, initialBody.replace("123.450", "123.451")).statusCode());
        assertEquals(409, checkout(guest1, cart1, key1, initialBody.replace(quote, "0".repeat(64))).statusCode());
        assertEquals(404, checkout(guest2, cart1, key1, initialBody).statusCode());
        var renamedFirst = firstJson.replace("\"name\":\"Laptop\"", "\"name\":\"Updated Laptop\"");
        var renameRequest = renamedFirst.substring(0, renamedFirst.length() - 1) + ",\"version\":0}";
        assertEquals(200, put(adminClient, "/api/admin/products/" + firstId, renameRequest).statusCode());
        assertEquals(409, checkout(guest1, cart1, key1, initialBody).statusCode());
        var updatedQuote = mapper.readTree(get(guest1, "/api/carts/current").body()).get("quote").asText();
        var body = initialBody.replace(quote, updatedQuote);
        var attempt1 = CompletableFuture.supplyAsync(() -> checkoutUnchecked(guest1, cart1, key1, body));
        var attempt2 = CompletableFuture.supplyAsync(() -> checkoutUnchecked(guest2, cart2, key2, body));
        var result1 = attempt1.join();
        var result2 = attempt2.join();
        assertEquals(Set.of(200, 409), Set.of(result1.statusCode(), result2.statusCode()),
                result1.body() + " / " + result2.body());
        var winner = result1.statusCode() == 200 ? guest1 : guest2;
        var loser = result1.statusCode() == 200 ? guest2 : guest1;
        var winnerCart = result1.statusCode() == 200 ? cart1 : cart2;
        var loserCart = result1.statusCode() == 200 ? cart2 : cart1;
        var winnerKey = result1.statusCode() == 200 ? key1 : key2;
        var loserKey = result1.statusCode() == 200 ? key2 : key1;
        var success = result1.statusCode() == 200 ? result1 : result2;
        var orderId = mapper.readTree(success.body()).get("id").asText();
        assertNotNull(mapper.readTree(success.body()).get("reservationExpiresAt"));
        jdbc.update("delete from checkout_rate_limits");
        var repeated = checkout(winner, winnerCart, winnerKey, body);
        assertEquals(200, repeated.statusCode(), repeated.body());
        assertEquals(orderId, mapper.readTree(repeated.body()).get("id").asText());
        var recovered = receipt(winner, winnerCart, winnerKey);
        assertEquals(200, recovered.statusCode(), recovered.body());
        assertEquals(orderId, mapper.readTree(recovered.body()).get("id").asText());
        assertEquals(404, receipt(loser, winnerCart, winnerKey).statusCode());
        assertEquals(404, receipt(winner, winnerCart, UUID.randomUUID().toString()).statusCode());
        assertEquals(409, checkout(winner, winnerCart, winnerKey, body.replace("Buyer", "Other")).statusCode());
        assertEquals(409, checkout(winner, winnerCart, UUID.randomUUID().toString(), body).statusCode());
        assertEquals(1L, jdbc.queryForObject("select reserved_qty from inventory where product_id = ?",
                Long.class, UUID.fromString(firstId)));
        assertEquals(2, jdbc.queryForObject("select count(*) from notification_outbox where order_id = ?",
                Integer.class, UUID.fromString(orderId)));
        assertEquals(1, jdbc.queryForObject("select count(*) from orders where id = ?",
                Integer.class, UUID.fromString(orderId)));
        assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.update(
                "update order_items set quantity = 2 where order_id = ?", UUID.fromString(orderId)));

        var associate = staff.create(new StaffController.CreateStaffRequest("associate@example.test", "Associate",
                "associate-test-password", Set.of(StaffController.Role.ASSOCIATE)), admin);
        var associateClient = login(associate.email(), "associate-test-password");
        assertEquals(401, get(HttpClient.newHttpClient(), "/api/admin/notifications").statusCode());
        assertEquals(403, get(associateClient, "/api/admin/notifications").statusCode());
        var notifications = get(managerClient, "/api/admin/notifications?status=PENDING");
        assertEquals(200, notifications.statusCode(), notifications.body());
        var queued = mapper.readTree(notifications.body()).get("items");
        assertEquals(2, queued.size());
        assertEquals(orderId, queued.get(0).get("orderId").asText());
        assertEquals("PENDING", queued.get(0).get("status").asText());
        assertFalse(notifications.body().contains("+96512345678"));
        assertEquals(400, get(managerClient, "/api/admin/notifications?status=INVALID").statusCode());
        var notificationId = UUID.fromString(queued.get(0).get("id").asText());
        var notificationPath = "/api/admin/notifications/" + notificationId + "/cancel";
        assertEquals(403, post(associateClient, notificationPath, "{\"reason\":\"Not needed\"}").statusCode());
        assertEquals(400, post(managerClient, notificationPath, "{\"reason\":\"   \"}").statusCode());
        assertEquals(404, post(managerClient, "/api/admin/notifications/" + UUID.randomUUID()
                + "/cancel", "{\"reason\":\"Not needed\"}").statusCode());
        jdbc.update("update notification_outbox set sync_status = 'UNCERTAIN' where id = ?", notificationId);
        assertEquals(409, post(managerClient, notificationPath, "{\"reason\":\"Not needed\"}").statusCode());
        jdbc.update("update notification_outbox set sync_status = 'IN_PROGRESS' where id = ?", notificationId);
        assertEquals(409, post(managerClient, notificationPath, "{\"reason\":\"Not needed\"}").statusCode());
        jdbc.update("update notification_outbox set sync_status = 'PENDING' where id = ?", notificationId);
        assertEquals(204, post(managerClient, notificationPath, "{\"reason\":\"Sent manually\"}").statusCode());
        assertEquals(204, post(managerClient, notificationPath, "{\"reason\":\"Sent manually\"}").statusCode());
        assertEquals("CANCELLED", jdbc.queryForObject("select sync_status from notification_outbox where id = ?",
                String.class, notificationId));
        assertEquals(1, jdbc.queryForObject("""
                select count(*) from audit_logs where entity_id = ? and action = 'NOTIFICATION_CANCELLED'
                """, Integer.class, notificationId));
        assertEquals("AWAITING_PAYMENT_LINK", jdbc.queryForObject("select order_status from orders where id = ?",
                String.class, UUID.fromString(orderId)));
        var orderPath = "/api/admin/orders/" + orderId;
        assertEquals(401, get(HttpClient.newHttpClient(), "/api/admin/order-reminders").statusCode());
        assertTrue(reminderContains(associateClient, orderId));
        assertTrue(reminderContains(managerClient, orderId));
        var associateCapabilities = get(associateClient, "/api/admin/orders/capabilities");
        assertEquals(200, associateCapabilities.statusCode(), associateCapabilities.body());
        assertFalse(mapper.readTree(associateCapabilities.body()).get("canConfirm").asBoolean());
        assertEquals(403, get(associateClient, "/api/admin/orders/assignees").statusCode());
        assertEquals(200, get(managerClient, "/api/admin/orders/assignees").statusCode());
        assertEquals(200, get(associateClient, orderPath).statusCode());
        assertEquals(403, post(associateClient, orderPath + "/confirm", "{}").statusCode());
        assertEquals(403, post(associateClient, orderPath + "/cancel", "{}").statusCode());
        assertEquals(409, post(managerClient, orderPath + "/link-sent", "{}").statusCode());
        assertEquals(400, put(managerClient, orderPath + "/payment-link", "{\"url\":\"http://example.test/pay\"}").statusCode());
        assertEquals(200, put(managerClient, orderPath + "/payment-link",
                "{\"url\":\"https://example.test/pay\"}").statusCode());
        assertEquals(200, post(managerClient, orderPath + "/assignment", "{\"userId\":\"" + managerId + "\"}").statusCode());
        assertEquals(403, get(associateClient, orderPath).statusCode());
        assertFalse(reminderContains(associateClient, orderId));
        assertEquals(200, post(managerClient, orderPath + "/link-sent", "{}").statusCode());
        assertFalse(reminderContains(managerClient, orderId));
        jdbc.update("update orders set payment_link_sent_at = now() - interval '59 minutes' where id = ?",
                UUID.fromString(orderId));
        assertFalse(reminderContains(managerClient, orderId));
        jdbc.update("update orders set payment_link_sent_at = now() - interval '2 hours 5 minutes' where id = ?",
                UUID.fromString(orderId));
        assertTrue(reminderContains(managerClient, orderId));
        assertFalse(reminderContains(associateClient, orderId));
        assertTrue(jdbc.queryForObject("""
                select reservation_expires_at > now() + interval '23 hours' from orders where id = ?
                """, Boolean.class, UUID.fromString(orderId)));
        assertEquals(200, post(managerClient, orderPath + "/confirm", "{}").statusCode());
        assertFalse(reminderContains(managerClient, orderId));
        assertEquals(200, post(managerClient, orderPath + "/confirm", "{}").statusCode());
        assertEquals(0L, jdbc.queryForObject("select on_hand_qty from inventory where product_id = ?",
                Long.class, UUID.fromString(firstId)));
        assertEquals(0L, jdbc.queryForObject("select reserved_qty from inventory where product_id = ?",
                Long.class, UUID.fromString(firstId)));
        assertEquals(1, jdbc.queryForObject("""
                select count(*) from inventory_ledger where order_id = ? and action = 'CONFIRM'
                """, Integer.class, UUID.fromString(orderId)));
        assertEquals(409, post(managerClient, orderPath + "/cancel", "{}").statusCode());

        assertEquals(200, post(managerClient, "/api/admin/inventory/" + firstId + "/adjustments",
                "{\"delta\":2,\"reason\":\"restock\"}").statusCode());
        var secondOrder = checkout(loser, loserCart, loserKey, body);
        assertEquals(200, secondOrder.statusCode(), secondOrder.body());
        var secondOrderId = mapper.readTree(secondOrder.body()).get("id").asText();
        var secondPath = "/api/admin/orders/" + secondOrderId;
        assertEquals(200, post(managerClient, secondPath + "/cancel", "{}").statusCode());
        assertEquals(200, post(managerClient, secondPath + "/cancel", "{}").statusCode());
        assertEquals(0L, jdbc.queryForObject("select reserved_qty from inventory where product_id = ?",
                Long.class, UUID.fromString(firstId)));
        assertEquals(1, jdbc.queryForObject("""
                select count(*) from inventory_ledger where order_id = ? and action = 'RELEASE'
                """, Integer.class, UUID.fromString(secondOrderId)));

        var guest3 = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        var cart3 = mapper.readTree(post(guest3, "/api/carts", "{}").body()).get("id").asText();
        assertEquals(200, put(guest3, "/api/carts/" + cart3 + "/items/" + firstId, "{\"quantity\":1}").statusCode());
        assertEquals(200, put(guest3, "/api/carts/" + cart3 + "/items/" + secondId, "{\"quantity\":1}").statusCode());
        var quote3 = mapper.readTree(get(guest3, "/api/carts/current").body()).get("quote").asText();
        assertEquals(200, post(managerClient, "/api/admin/inventory/" + secondId + "/adjustments",
                "{\"delta\":-1,\"reason\":\"correction\"}").statusCode());
        assertEquals(409, checkout(guest3, cart3, UUID.randomUUID().toString(),
                body.replace("123.450", "246.900").replace(updatedQuote, quote3)).statusCode());
        assertEquals(0L, jdbc.queryForObject("select reserved_qty from inventory where product_id = ?",
                Long.class, UUID.fromString(firstId)));
        assertEquals("ACTIVE", jdbc.queryForObject("select status from carts where id = ?", String.class,
                UUID.fromString(cart3)));
        assertEquals(2, jdbc.queryForObject("""
                select count(*) from notification_outbox where order_id = ?
                """, Integer.class, UUID.fromString(secondOrderId)));

        jdbc.update("delete from checkout_rate_limits");
        var guest4 = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        var cart4 = mapper.readTree(post(guest4, "/api/carts", "{}").body()).get("id").asText();
        assertEquals(200, put(guest4, "/api/carts/" + cart4 + "/items/" + firstId, "{\"quantity\":1}").statusCode());
        var quote4 = mapper.readTree(get(guest4, "/api/carts/current").body()).get("quote").asText();
        var expiring = checkout(guest4, cart4, UUID.randomUUID().toString(), body.replace(updatedQuote, quote4));
        assertEquals(200, expiring.statusCode(), expiring.body());
        var expiringId = UUID.fromString(mapper.readTree(expiring.body()).get("id").asText());
        jdbc.update("update orders set reservation_expires_at = now() - interval '1 minute' where id = ?", expiringId);
        assertEquals(409, post(managerClient, "/api/admin/orders/" + expiringId + "/confirm", "{}").statusCode());
        var expiry = context.getBean("reservationExpiry");
        var run1 = CompletableFuture.runAsync(() -> ReflectionTestUtils.invokeMethod(expiry, "expire"));
        var run2 = CompletableFuture.runAsync(() -> ReflectionTestUtils.invokeMethod(expiry, "expire"));
        CompletableFuture.allOf(run1, run2).join();
        assertEquals("CANCELLED", jdbc.queryForObject("select order_status from orders where id = ?",
                String.class, expiringId));
        assertEquals(0L, jdbc.queryForObject("select reserved_qty from inventory where product_id = ?",
                Long.class, UUID.fromString(firstId)));
        assertEquals(1, jdbc.queryForObject("""
                select count(*) from inventory_ledger where order_id = ? and action = 'RELEASE'
                """, Integer.class, expiringId));
        assertEquals(1, jdbc.queryForObject("""
                select count(*) from audit_logs where entity_id = ? and action = 'ORDER_RESERVATION_EXPIRED'
                """, Integer.class, expiringId));
        assertEquals(2, jdbc.queryForObject("""
                select count(*) from notification_outbox where order_id = ? and sync_status = 'CANCELLED'
                """, Integer.class, expiringId));

        var guest5 = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        var cart5 = mapper.readTree(post(guest5, "/api/carts", "{}").body()).get("id").asText();
        assertEquals(200, put(guest5, "/api/carts/" + cart5 + "/items/" + firstId, "{\"quantity\":1}").statusCode());
        var quote5 = mapper.readTree(get(guest5, "/api/carts/current").body()).get("quote").asText();
        var sentOrder = checkout(guest5, cart5, UUID.randomUUID().toString(), body.replace(updatedQuote, quote5));
        assertEquals(200, sentOrder.statusCode(), sentOrder.body());
        var sentId = UUID.fromString(mapper.readTree(sentOrder.body()).get("id").asText());
        var sentPath = "/api/admin/orders/" + sentId;
        assertEquals(200, put(managerClient, sentPath + "/payment-link",
                "{\"url\":\"https://example.test/pay\"}").statusCode());
        assertEquals(200, post(managerClient, sentPath + "/link-sent", "{}").statusCode());
        jdbc.update("update orders set reservation_expires_at = now() - interval '1 minute' where id = ?", sentId);
        assertEquals(409, post(managerClient, sentPath + "/confirm", "{}").statusCode());
        ReflectionTestUtils.invokeMethod(expiry, "expire");
        assertEquals("CANCELLED", jdbc.queryForObject("select order_status from orders where id = ?",
                String.class, sentId));
        assertEquals(1, jdbc.queryForObject("""
                select count(*) from inventory_ledger where order_id = ? and action = 'RELEASE'
                """, Integer.class, sentId));

        var guest6 = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        var cart6 = mapper.readTree(post(guest6, "/api/carts", "{}").body()).get("id").asText();
        assertEquals(200, put(guest6, "/api/carts/" + cart6 + "/items/" + firstId, "{\"quantity\":1}").statusCode());
        var quote6 = mapper.readTree(get(guest6, "/api/carts/current").body()).get("quote").asText();
        var unpaid = checkout(guest6, cart6, UUID.randomUUID().toString(), body.replace(updatedQuote, quote6));
        assertEquals(200, unpaid.statusCode(), unpaid.body());
        var unpaidId = UUID.fromString(mapper.readTree(unpaid.body()).get("id").asText());
        var unpaidPath = "/api/admin/orders/" + unpaidId;
        assertTrue(reminderContains(managerClient, unpaidId.toString()));
        assertEquals(200, post(managerClient, "/api/admin/inventory/" + firstId + "/adjustments",
                "{\"delta\":-1,\"reason\":\"test stock contention\"}").statusCode());
        assertEquals(403, post(associateClient, sentPath + "/confirm-after-cancellation", "{}").statusCode());
        assertEquals(409, post(managerClient, sentPath + "/confirm-after-cancellation", "{}").statusCode());
        assertEquals("CANCELLED", jdbc.queryForObject("select order_status from orders where id = ?",
                String.class, sentId));
        assertEquals(1L, jdbc.queryForObject("select reserved_qty from inventory where product_id = ?",
                Long.class, UUID.fromString(firstId)));
        assertEquals(200, post(managerClient, unpaidPath + "/cancel", "{}").statusCode());
        assertFalse(reminderContains(managerClient, unpaidId.toString()));
        var late1 = CompletableFuture.supplyAsync(() -> postUnchecked(managerClient,
                "/api/admin/orders/" + expiringId + "/confirm-after-cancellation", "{}"));
        var late2 = CompletableFuture.supplyAsync(() -> postUnchecked(managerClient,
                sentPath + "/confirm-after-cancellation", "{}"));
        var lateResult1 = late1.join();
        var lateResult2 = late2.join();
        assertEquals(Set.of(200, 409), Set.of(lateResult1.statusCode(), lateResult2.statusCode()),
                lateResult1.body() + " / " + lateResult2.body());
        var lateWinner = lateResult1.statusCode() == 200 ? expiringId : sentId;
        var lateLoser = lateResult1.statusCode() == 200 ? sentId : expiringId;
        assertEquals(200, post(managerClient,
                "/api/admin/orders/" + lateWinner + "/confirm-after-cancellation", "{}").statusCode());
        assertEquals("CANCELLED", jdbc.queryForObject("select order_status from orders where id = ?",
                String.class, lateLoser));
        assertEquals(0L, jdbc.queryForObject("select on_hand_qty from inventory where product_id = ?",
                Long.class, UUID.fromString(firstId)));
        assertEquals(1, jdbc.queryForObject("""
                select count(*) from inventory_ledger where order_id = ? and action = 'RECONFIRM'
                """, Integer.class, lateWinner));
        assertEquals(1, jdbc.queryForObject("""
                select count(*) from audit_logs where entity_id = ? and action = 'ORDER_CONFIRMED_AFTER_CANCELLATION'
                """, Integer.class, lateWinner));

        jdbc.update("delete from checkout_rate_limits");
        var attempts = IntStream.range(0, 12).mapToObj(index -> CompletableFuture.supplyAsync(() ->
                checkoutUnchecked(guest4, cart4, UUID.randomUUID().toString(), "{}"))).toList();
        var limited = attempts.stream().map(CompletableFuture::join).toList();
        assertEquals(10, limited.stream().filter(response -> response.statusCode() == 400).count());
        assertEquals(2, limited.stream().filter(response -> response.statusCode() == 429).count());
        assertTrue(limited.stream().filter(response -> response.statusCode() == 429)
                .allMatch(response -> response.headers().firstValue("Retry-After").isPresent()));
        jdbc.update("delete from checkout_rate_limits");
        for (var entry : new String[][] {{firstId, renamedFirst, "1"}, {secondId, secondJson, "0"}}) {
            var inactive = entry[1].replace("\"active\":true", "\"active\":false");
            inactive = inactive.substring(0, inactive.length() - 1) + ",\"version\":" + entry[2] + "}";
            assertEquals(200, put(adminClient, "/api/admin/products/" + entry[0], inactive).statusCode());
        }
    }

    private void verifyCustomerAccounts(HttpClient adminClient, HttpClient managerClient, String productJson)
            throws Exception {
        var mapper = JsonMapper.builder().build();
        var customerId = UUID.randomUUID();
        var otherId = UUID.randomUUID();
        var unverifiedId = UUID.randomUUID();
        var hash = passwords.encode("customer-test-password");
        jdbc.update("""
                insert into customer_accounts (id, display_name, email, email_verified, password_hash)
                values (?, 'Customer', 'customer@example.test', true, ?),
                       (?, 'Other', 'other@example.test', true, ?),
                       (?, 'Unverified', 'unverified@example.test', false, ?)
                """, customerId, hash, otherId, hash, unverifiedId, hash);
        var product = post(adminClient, "/api/admin/products", productJson.replace("LAP-1", "ACCOUNT-1"));
        assertEquals(201, product.statusCode(), product.body());
        var productId = mapper.readTree(product.body()).get("id").asText();
        assertEquals(200, post(managerClient, "/api/admin/inventory/" + productId + "/adjustments",
                "{\"delta\":5,\"reason\":\"account test\"}").statusCode());
        var guest = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        var guestCart = mapper.readTree(post(guest, "/api/carts", "{}").body()).get("id").asText();
        assertEquals(200, put(guest, "/api/carts/" + guestCart + "/items/" + productId,
                "{\"quantity\":1}").statusCode());
        var guestQuote = mapper.readTree(get(guest, "/api/carts/current").body()).get("quote").asText();
        var body = "{\"name\":\"Buyer\",\"phone\":\"+96512345678\",\"address\":\"Kuwait City\","
                + "\"expectedTotal\":\"123.450\",\"expectedQuote\":\"" + guestQuote + "\",\"whatsappConsent\":true}";
        var guestOrder = checkout(guest, guestCart, UUID.randomUUID().toString(), body);
        assertEquals(200, guestOrder.statusCode(), guestOrder.body());
        var guestOrderId = mapper.readTree(guestOrder.body()).get("id").asText();
        assertEquals(200, post(managerClient, "/api/admin/orders/" + guestOrderId + "/cancel", "{}").statusCode());

        assertEquals(401, get(guest, "/api/customer/orders").statusCode());
        assertEquals(401, customerLogin(guest, "unverified@example.test", "customer-test-password").statusCode());
        assertEquals(401, customerLogin(guest, "customer@example.test", "wrong-password").statusCode());
        var mixedGuestCart = mapper.readTree(post(adminClient, "/api/carts", "{}").body()).get("id").asText();
        assertEquals(200, put(adminClient, "/api/carts/" + mixedGuestCart + "/items/" + productId,
                "{\"quantity\":1}").statusCode());
        assertEquals(204, customerLogin(adminClient, "CUSTOMER@example.test", "customer-test-password").statusCode());
        assertEquals(200, get(adminClient, "/api/admin/users/me").statusCode());
        assertEquals(200, get(adminClient, "/api/customer/me").statusCode());
        assertEquals(404, get(adminClient, "/api/carts/current").statusCode());
        assertEquals("ACTIVE", jdbc.queryForObject("select status from carts where id = ?",
                String.class, UUID.fromString(mixedGuestCart)));
        var prepare1 = CompletableFuture.supplyAsync(() -> postUnchecked(adminClient, "/api/carts", "{}"));
        var prepare2 = CompletableFuture.supplyAsync(() -> postUnchecked(adminClient, "/api/carts", "{}"));
        var prepared = prepare1.join();
        var preparedAgain = prepare2.join();
        assertEquals(Set.of(200, 201), Set.of(prepared.statusCode(), preparedAgain.statusCode()),
                prepared.body() + " / " + preparedAgain.body());
        var accountCart = mapper.readTree(prepared.body()).get("id").asText();
        assertEquals(accountCart, mapper.readTree(preparedAgain.body()).get("id").asText());
        assertEquals("ABANDONED", jdbc.queryForObject("select status from carts where id = ?",
                String.class, UUID.fromString(mixedGuestCart)));
        var accountView = mapper.readTree(get(adminClient, "/api/carts/current").body());
        assertEquals(1, accountView.get("items").get(0).get("quantity").asInt());
        assertEquals(404, get(adminClient, "/api/customer/orders/" + guestOrderId).statusCode());
        assertEquals(0, mapper.readTree(get(adminClient, "/api/customer/orders").body()).get("items").size());

        var signedInGuest = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        var unmergedCart = mapper.readTree(post(signedInGuest, "/api/carts", "{}").body()).get("id").asText();
        assertEquals(200, put(signedInGuest, "/api/carts/" + unmergedCart + "/items/" + productId,
                "{\"quantity\":1}").statusCode());
        var unmergedQuote = mapper.readTree(get(signedInGuest, "/api/carts/current").body()).get("quote").asText();
        assertEquals(204, customerLogin(signedInGuest, "customer@example.test", "customer-test-password").statusCode());
        var unmergedOrder = checkout(signedInGuest, unmergedCart, UUID.randomUUID().toString(),
                body.replace(guestQuote, unmergedQuote));
        assertEquals(200, unmergedOrder.statusCode(), unmergedOrder.body());
        var unmergedOrderId = UUID.fromString(mapper.readTree(unmergedOrder.body()).get("id").asText());
        assertNull(jdbc.queryForObject("select customer_id from orders where id = ?", UUID.class, unmergedOrderId));
        assertEquals(404, get(signedInGuest, "/api/customer/orders/" + unmergedOrderId).statusCode());
        assertEquals(200, post(managerClient, "/api/admin/orders/" + unmergedOrderId + "/cancel", "{}").statusCode());

        var other = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        assertEquals(204, customerLogin(other, "other@example.test", "customer-test-password").statusCode());
        assertEquals(201, post(other, "/api/carts", "{}").statusCode());
        assertEquals(404, put(other, "/api/carts/" + accountCart + "/items/" + productId,
                "{\"quantity\":1}").statusCode());
        var accountBody = body.replace(guestQuote, accountView.get("quote").asText());
        var accountOrder = checkout(adminClient, accountCart, UUID.randomUUID().toString(), accountBody);
        assertEquals(200, accountOrder.statusCode(), accountOrder.body());
        var accountOrderId = mapper.readTree(accountOrder.body()).get("id").asText();
        assertEquals(customerId, jdbc.queryForObject("select customer_id from orders where id = ?",
                UUID.class, UUID.fromString(accountOrderId)));
        assertEquals(1, mapper.readTree(get(adminClient, "/api/customer/orders").body()).get("items").size());
        assertEquals(200, get(adminClient, "/api/customer/orders/" + accountOrderId).statusCode());
        assertEquals(404, get(other, "/api/customer/orders/" + accountOrderId).statusCode());
        verifyReviews(adminClient, other, managerClient, productId, accountOrderId);

        var secondAccountCart = mapper.readTree(post(adminClient, "/api/carts", "{}").body()).get("id").asText();
        assertEquals(200, put(adminClient, "/api/carts/" + secondAccountCart + "/items/" + productId,
                "{\"quantity\":2}").statusCode());
        assertEquals(204, delete(adminClient, "/api/customer/session").statusCode());
        assertEquals(200, get(adminClient, "/api/admin/users/me").statusCode());
        var conflictGuest = mapper.readTree(post(adminClient, "/api/carts", "{}").body()).get("id").asText();
        assertEquals(200, put(adminClient, "/api/carts/" + conflictGuest + "/items/" + productId,
                "{\"quantity\":4}").statusCode());
        assertEquals(204, customerLogin(adminClient, "customer@example.test", "customer-test-password").statusCode());
        var conflict = post(adminClient, "/api/carts", "{}");
        assertEquals(200, conflict.statusCode(), conflict.body());
        assertTrue(mapper.readTree(conflict.body()).get("mergeWarning").asText().contains("could not be merged"));
        assertEquals(secondAccountCart, mapper.readTree(conflict.body()).get("id").asText());
        assertEquals(2, mapper.readTree(get(adminClient, "/api/carts/current").body())
                .get("items").get(0).get("quantity").asInt());
        assertEquals("ACTIVE", jdbc.queryForObject("select status from carts where id = ?",
                String.class, UUID.fromString(conflictGuest)));
        assertEquals(4L, jdbc.queryForObject("select quantity from cart_items where cart_id = ? and product_id = ?",
                Long.class, UUID.fromString(conflictGuest), UUID.fromString(productId)));

        var clean = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        assertEquals(204, customerLogin(clean, "customer@example.test", "customer-test-password").statusCode());
        var staleQuote = mapper.readTree(get(clean, "/api/carts/current").body()).get("quote").asText();
        jdbc.update("update carts set updated_at = now() - interval '61 days' where id = ?",
                UUID.fromString(secondAccountCart));
        assertEquals(404, checkout(clean, secondAccountCart, UUID.randomUUID().toString(),
                body.replace("123.450", "240.000").replace(guestQuote, staleQuote)).statusCode());
        var newCart = post(clean, "/api/carts", "{}");
        assertEquals(201, newCart.statusCode(), newCart.body());
        assertNotEquals(secondAccountCart, mapper.readTree(newCart.body()).get("id").asText());
        assertEquals("ABANDONED", jdbc.queryForObject("select status from carts where id = ?",
                String.class, UUID.fromString(secondAccountCart)));
        assertEquals(0, jdbc.queryForObject("select count(*) from cart_items where cart_id = ?",
                Integer.class, UUID.fromString(secondAccountCart)));

        jdbc.update("delete from customer_login_limits");
        assertEquals(400, put(clean, "/api/customer/password",
                "{\"currentPassword\":\"wrong-password\",\"newPassword\":\"new-customer-password\"}").statusCode());
        assertEquals(204, put(clean, "/api/customer/password",
                "{\"currentPassword\":\"customer-test-password\",\"newPassword\":\"new-customer-password\"}").statusCode());
        assertEquals(401, get(adminClient, "/api/customer/me").statusCode());
        assertEquals(200, get(adminClient, "/api/admin/users/me").statusCode());
        assertEquals(204, customerLogin(adminClient, "customer@example.test", "new-customer-password").statusCode());
        assertEquals(204, delete(adminClient, "/api/customer/session").statusCode());
        assertEquals(200, get(adminClient, "/api/admin/users/me").statusCode());
        jdbc.update("delete from customer_login_limits");
        for (var index = 0; index < 10; index++) {
            assertEquals(401, customerLogin(guest, "missing@example.test", "wrong-password").statusCode());
        }
        var limited = customerLogin(guest, "missing@example.test", "wrong-password");
        assertEquals(429, limited.statusCode());
        assertTrue(limited.headers().firstValue("Retry-After").isPresent());
    }

    /** Verified-purchase reviews: buyers only, once per product, hidden until staff approval. */
    private void verifyReviews(HttpClient buyer, HttpClient nonBuyer, HttpClient managerClient, String productId,
                               String orderId) throws Exception {
        var mapper = JsonMapper.builder().build();
        var eligibility = "/api/customer/reviews/eligibility?productId=" + productId;
        var review = "{\"productId\":\"" + productId + "\",\"rating\":4,\"title\":\"Solid\",\"body\":\"Works well.\"}";
        assertEquals("NOT_PURCHASED", mapper.readTree(get(buyer, eligibility).body()).get("status").asText());
        assertEquals(403, post(buyer, "/api/customer/reviews", review).statusCode());
        assertEquals(200, post(managerClient, "/api/admin/orders/" + orderId + "/confirm", "{}").statusCode());

        assertEquals("CAN_REVIEW", mapper.readTree(get(buyer, eligibility).body()).get("status").asText());
        var submitted = post(buyer, "/api/customer/reviews", review);
        assertEquals(201, submitted.statusCode(), submitted.body());
        var reviewId = mapper.readTree(submitted.body()).get("id").asText();
        assertEquals(409, post(buyer, "/api/customer/reviews", review).statusCode());
        assertEquals(403, post(nonBuyer, "/api/customer/reviews", review).statusCode());
        assertEquals("ALREADY_REVIEWED", mapper.readTree(get(buyer, eligibility).body()).get("status").asText());
        assertEquals(0, mapper.readTree(get(buyer, "/api/products/" + productId + "/reviews").body())
                .get("summary").get("count").asInt());

        assertEquals(204, post(managerClient, "/api/admin/reviews/" + reviewId + "/approve", "{}").statusCode());
        assertEquals(409, post(managerClient, "/api/admin/reviews/" + reviewId + "/reject", "{}").statusCode());
        var published = mapper.readTree(get(nonBuyer, "/api/products/" + productId + "/reviews").body());
        assertEquals(1, published.get("summary").get("count").asInt());
        assertEquals("4.0", published.get("summary").get("average").asText());
        assertEquals("Customer", published.get("items").get(0).get("authorName").asText());
        assertEquals(0, new java.math.BigDecimal("4.0").compareTo(jdbc.queryForObject(
                "select rating_average from product_metrics where product_id = ?", java.math.BigDecimal.class,
                UUID.fromString(productId))), "approving a review publishes the rating to the catalog");
        assertEquals(1L, jdbc.queryForObject("""
                select count(*) from audit_logs where action = 'REVIEW_MODERATED' and entity_id = ?
                """, Long.class, UUID.fromString(reviewId)));
        assertEquals(200, get(nonBuyer, "/api/products/" + productId + "/also-bought").statusCode());
    }

    /** Typo-tolerant search, filters, facets, sorting, cursor paging, suggestions, ratings and popularity badges. */
    private void verifyDiscovery(HttpClient adminClient, String productJson) throws Exception {
        var mapper = JsonMapper.builder().build();
        var categoryId = mapper.readTree(productJson).get("categoryId").asText();
        var anonymous = HttpClient.newHttpClient();
        String wirelessId = null;
        String wiredId = null;
        for (var spec : new String[][] {
                {"HP-WL", "Wireless Noise Cancelling Headphones", "Acme", "Connection: Bluetooth\\nBattery: 30 h", "50.000"},
                {"HP-WD", "Wired Studio Headphones", "Zenith", "Connection: Cable\\nBattery: None", "20.000"}}) {
            var json = "{\"categoryId\":\"" + categoryId + "\",\"sku\":\"" + spec[0] + "\",\"name\":\"" + spec[1]
                    + "\",\"brand\":\"" + spec[2] + "\",\"description\":\"\",\"specifications\":\"" + spec[3]
                    + "\",\"active\":true,\"storefrontChannel\":\"BOTH\",\"prices\":["
                    + "{\"channel\":\"RETAIL\",\"minQuantity\":1,\"unitPrice\":\"" + spec[4] + "\"},"
                    + "{\"channel\":\"CORPORATE\",\"minQuantity\":1,\"unitPrice\":\"" + spec[4] + "\"}]}";
            var created = post(adminClient, "/api/admin/products", json);
            assertEquals(201, created.statusCode(), created.body());
            var id = mapper.readTree(created.body()).get("id").asText();
            if (spec[0].equals("HP-WL")) wirelessId = id; else wiredId = id;
        }
        var typo = mapper.readTree(get(anonymous, "/api/products?search=headphnes").body()).get("items");
        assertEquals(2, typo.size(), "misspelled search should still find both headphones");
        var cheapestFirst = mapper.readTree(get(anonymous, "/api/products?search=headphones&sort=PRICE_ASC").body());
        assertEquals(wiredId, cheapestFirst.get("items").get(0).get("id").asText());
        assertEquals(1, mapper.readTree(get(anonymous, "/api/products?search=headphones&brand=Acme").body())
                .get("items").size());
        var cable = mapper.readTree(get(anonymous, "/api/products?search=headphones&attr=Connection:Cable").body());
        assertEquals(wiredId, cable.get("items").get(0).get("id").asText());
        assertEquals(1, cable.get("items").size());
        assertEquals(wirelessId, mapper.readTree(get(anonymous, "/api/products?search=headphones&minPrice=30").body())
                .get("items").get(0).get("id").asText());
        var paged = mapper.readTree(get(anonymous, "/api/products?search=headphones&limit=1").body());
        assertEquals("1", paged.get("nextCursor").asText());
        assertEquals(1, mapper.readTree(get(anonymous, "/api/products?search=headphones&limit=1&after=1").body())
                .get("items").size());
        assertEquals(400, get(anonymous, "/api/products?after=not-a-cursor").statusCode());

        var facets = mapper.readTree(get(anonymous, "/api/products/facets?search=headphones").body());
        assertEquals(2, facets.get("total").asInt());
        assertEquals("20.000", facets.get("minPrice").asText());
        assertEquals(2, facets.get("brands").size());
        assertTrue(facets.get("attributes").toString().contains("Connection"));
        assertTrue(get(anonymous, "/api/products/suggestions?q=headph").body().contains("Headphones"));

        var metrics = context.getBean(com.store.catalog.ProductMetrics.class);
        metrics.recordRating(UUID.fromString(wirelessId), new java.math.BigDecimal("4.25"), 4);
        var rated = mapper.readTree(get(anonymous, "/api/products?search=headphones&minRating=4").body()).get("items");
        assertEquals(1, rated.size());
        assertEquals(wirelessId, rated.get(0).get("id").asText());
        assertEquals("4.3", rated.get(0).get("rating").asText());

        metrics.replacePopularity(java.util.Map.of(UUID.fromString(wiredId), 12));
        var popular = mapper.readTree(get(anonymous, "/api/products?search=headphones&sort=BEST_SELLING").body())
                .get("items").get(0);
        assertEquals(wiredId, popular.get("id").asText());
        assertTrue(popular.get("bestSeller").asBoolean());
        assertEquals(10, popular.get("boughtLastMonth").asInt());
        verifyDiscounts(adminClient, categoryId, wirelessId, wiredId);
    }

    /** Category and product discounts: best price wins, schedules, search/sort on effective price, cart, audit. */
    private void verifyDiscounts(HttpClient adminClient, String categoryId, String wirelessId, String wiredId)
            throws Exception {
        var mapper = JsonMapper.builder().build();
        var anonymous = HttpClient.newHttpClient();
        var categorySale = post(adminClient, "/api/admin/discounts", "{\"scope\":\"CATEGORY\",\"categoryId\":\"" + categoryId
                + "\",\"channel\":\"RETAIL\",\"kind\":\"PERCENT\",\"value\":\"10\",\"label\":\"Audio week\",\"active\":true}");
        assertEquals(201, categorySale.statusCode(), categorySale.body());
        var wireless = mapper.readTree(get(anonymous, "/api/products/" + wirelessId).body()).get("prices").get(0);
        assertEquals("45.000", wireless.get("unitPrice").asText());
        assertEquals("50.000", wireless.get("listPrice").asText());
        assertEquals("Audio week", wireless.get("discountLabel").asText());

        var productSale = post(adminClient, "/api/admin/discounts", "{\"scope\":\"PRODUCT\",\"productId\":\"" + wirelessId
                + "\",\"channel\":\"BOTH\",\"kind\":\"AMOUNT\",\"value\":\"10.000\",\"active\":true}");
        assertEquals(201, productSale.statusCode(), productSale.body());
        var productSaleId = mapper.readTree(productSale.body()).get("id").asText();
        assertEquals(201, post(adminClient, "/api/admin/discounts", "{\"scope\":\"PRODUCT\",\"productId\":\"" + wirelessId
                + "\",\"channel\":\"RETAIL\",\"kind\":\"PERCENT\",\"value\":\"90\",\"startsAt\":\""
                + java.time.OffsetDateTime.now().plusDays(1) + "\",\"active\":true}").statusCode());
        assertEquals("40.000", mapper.readTree(get(anonymous, "/api/products/" + wirelessId).body())
                .get("prices").get(0).get("unitPrice").asText(), "lowest running price wins; future schedule ignored");
        var pricing = get(adminClient, "/api/admin/products/" + wirelessId + "/pricing").body();
        assertTrue(pricing.contains("\"channel\":\"CORPORATE\",\"minQuantity\":1,\"listPrice\":\"50.000\",\"unitPrice\":\"40.000\""),
                pricing);
        assertEquals("50.000", mapper.readTree(get(adminClient, "/api/admin/products/" + wirelessId).body())
                .get("prices").get(0).get("unitPrice").asText(), "the editor keeps the list price");
        var range = mapper.readTree(get(anonymous, "/api/products?search=headphones&minPrice=30&maxPrice=41").body())
                .get("items");
        assertEquals(1, range.size(), "price filters use the discounted price");
        assertEquals(wirelessId, range.get(0).get("id").asText());
        assertEquals("18.000", mapper.readTree(get(anonymous, "/api/products/" + wiredId).body())
                .get("prices").get(0).get("unitPrice").asText());

        assertEquals(200, post(adminClient, "/api/admin/inventory/" + wirelessId + "/adjustments",
                "{\"delta\":3,\"reason\":\"Discount test stock\"}").statusCode());
        var shopper = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        var cartId = mapper.readTree(post(shopper, "/api/carts", "{}").body()).get("id").asText();
        var added = post(shopper, "/api/carts/" + cartId + "/items/" + wirelessId, "{\"quantity\":2}");
        assertEquals(200, added.statusCode(), added.body());
        assertEquals("80.000", mapper.readTree(added.body()).get("total").asText(), "the cart charges the discounted price");
        verifyFriendlyCheckout(shopper, cartId, wirelessId);
        verifyStaffLists(adminClient, wirelessId, wiredId);

        assertEquals(400, post(adminClient, "/api/admin/discounts", "{\"scope\":\"PRODUCT\",\"productId\":\"" + wirelessId
                + "\",\"channel\":\"RETAIL\",\"kind\":\"PERCENT\",\"value\":\"150\",\"active\":true}").statusCode());
        assertEquals(400, post(adminClient, "/api/admin/discounts", "{\"scope\":\"CATEGORY\",\"channel\":\"RETAIL\","
                + "\"kind\":\"AMOUNT\",\"value\":\"1\",\"active\":true}").statusCode());
        assertEquals(400, post(adminClient, "/api/admin/discounts", "{\"scope\":\"PRODUCT\",\"productId\":\"" + wirelessId
                + "\",\"channel\":\"RETAIL\",\"kind\":\"AMOUNT\",\"value\":\"1\",\"startsAt\":\"2030-01-02T00:00:00Z\","
                + "\"endsAt\":\"2030-01-01T00:00:00Z\",\"active\":true}").statusCode());
        assertEquals(3, mapper.readTree(get(adminClient, "/api/admin/discounts?appliesTo=" + wirelessId).body()).size());

        assertEquals(204, delete(adminClient, "/api/admin/discounts/" + productSaleId).statusCode());
        assertEquals("45.000", mapper.readTree(get(anonymous, "/api/products/" + wirelessId).body())
                .get("prices").get(0).get("unitPrice").asText());
        assertEquals(4, jdbc.queryForObject("select count(*) from audit_logs where entity_type = 'PRICE_DISCOUNT'",
                Integer.class));
        jdbc.update("delete from price_discounts");
    }

    /** Arabic-digit phone, structured Kuwait address with shared location, and Arabic search terms. */
    private void verifyFriendlyCheckout(HttpClient shopper, String cartId, String productId) throws Exception {
        var mapper = JsonMapper.builder().build();
        jdbc.update("delete from checkout_rate_limits");
        var cart = mapper.readTree(get(shopper, "/api/carts/current").body());
        var tail = ",\"notes\":\"\",\"expectedTotal\":\"" + cart.get("total").asText() + "\",\"expectedQuote\":\""
                + cart.get("quote").asText() + "\",\"whatsappConsent\":true}";
        var delivery = "\"delivery\":{\"area\":\"Salmiya\",\"block\":\"10\",\"street\":\"Salem Al-Mubarak\",\"avenue\":\"\","
                + "\"house\":\"12\",\"floor\":\"2\",\"flat\":\"\",\"directions\":\"White gate\","
                + "\"latitude\":29.3341234,\"longitude\":48.0762345}";
        var badPhone = checkout(shopper, cartId, UUID.randomUUID().toString(),
                "{\"name\":\"Buyer\",\"phone\":\"+965 9999 123\"," + delivery + tail);
        assertEquals(400, badPhone.statusCode(), badPhone.body());
        assertTrue(badPhone.body().contains("valid phone number"), badPhone.body());
        var noAddress = checkout(shopper, cartId, UUID.randomUUID().toString(), "{\"name\":\"Buyer\",\"phone\":\"99991234\"" + tail);
        assertEquals(400, noAddress.statusCode(), noAddress.body());

        var placed = checkout(shopper, cartId, UUID.randomUUID().toString(),
                "{\"name\":\"Buyer\",\"phone\":\"+٩٦٥ ٩٩٩٩-١٢٣٤\",\"email\":\"Buyer@Example.COM\"," + delivery + tail);
        assertEquals(200, placed.statusCode(), placed.body());
        var orderId = UUID.fromString(mapper.readTree(placed.body()).get("id").asText());
        var row = jdbc.queryForMap("select customer_phone, customer_email, address, delivery_address::text as delivery "
                + "from orders where id = ?", orderId);
        assertEquals("+96599991234", row.get("customer_phone"));
        assertEquals("buyer@example.com", row.get("customer_email"));
        assertEquals("Salmiya, Block 10, Street Salem Al-Mubarak, House/Building 12, Floor 2\nDirections: White gate\n"
                + "Location: https://www.google.com/maps?q=29.334123,48.076235", row.get("address"));
        assertTrue(row.get("delivery").toString().contains("\"area\": \"Salmiya\""), row.get("delivery").toString());

        var anonymous = HttpClient.newHttpClient();
        var arabic = get(anonymous, "/api/products?search=" + URLEncoder.encode("سمّاعات", StandardCharsets.UTF_8));
        assertTrue(mapper.readTree(arabic.body()).get("items").toString().contains(productId), arabic.body());
    }

    /**
     * Staff inventory search/filters/low-stock levels and order search/status filters. At this point the wireless
     * headphones have 3 on hand with 2 reserved by the friendly-checkout order; the wired pair has no stock.
     */
    private void verifyStaffLists(HttpClient adminClient, String wirelessId, String wiredId) throws Exception {
        var mapper = JsonMapper.builder().build();
        var all = mapper.readTree(get(adminClient, "/api/admin/inventory?search=hp-w").body());
        assertEquals(2, all.get("total").asInt(), all.toString());
        var out = mapper.readTree(get(adminClient, "/api/admin/inventory?search=HP-W&filter=OUT").body()).get("items");
        assertEquals(1, out.size());
        assertEquals(wiredId, out.get(0).get("productId").asText());
        var low = mapper.readTree(get(adminClient, "/api/admin/inventory?search=HP-W&filter=LOW").body()).get("items");
        assertEquals(wirelessId, low.get(0).get("productId").asText(), "1 sellable unit is at or below the default level 3");
        assertEquals(1, low.get(0).get("sellable").asInt());
        assertEquals("LOW", low.get(0).get("level").asText());

        assertEquals(400, put(adminClient, "/api/admin/inventory/" + wirelessId + "/low-stock-threshold",
                "{\"lowStockThreshold\":-1}").statusCode());
        assertEquals(200, put(adminClient, "/api/admin/inventory/" + wirelessId + "/low-stock-threshold",
                "{\"lowStockThreshold\":0}").statusCode());
        var summary = mapper.readTree(get(adminClient, "/api/admin/inventory/summary?search=HP-W").body()).get("counts");
        assertEquals(1, summary.get("out").asInt());
        assertEquals(0, summary.get("low").asInt());
        assertEquals(1, summary.get("in").asInt(), "a product-specific level of 0 means 1 unit is not low");
        assertEquals(1, summary.get("reserved").asInt());
        var first = mapper.readTree(get(adminClient, "/api/admin/inventory?search=HP-W&sort=SELLABLE_DESC").body()).get("items").get(0);
        assertEquals(wirelessId, first.get("productId").asText());
        assertEquals(0, first.get("customThreshold").asInt());
        assertEquals(200, put(adminClient, "/api/admin/inventory/" + wirelessId + "/low-stock-threshold",
                "{\"lowStockThreshold\":null}").statusCode());
        assertEquals("LOW", mapper.readTree(get(adminClient, "/api/admin/inventory/" + wirelessId).body()).get("level").asText());
        assertEquals(2, jdbc.queryForObject("select count(*) from audit_logs where action = 'INVENTORY_LOW_STOCK_LEVEL_CHANGED'"
                + " and entity_id = ?", Integer.class, UUID.fromString(wirelessId)));
        assertEquals(400, get(adminClient, "/api/admin/inventory?filter=NOPE").statusCode());

        for (var search : new String[] { "buyer@example.com", "9999%201234", "%D9%A9%D9%A9%D9%A9%D9%A9" }) {
            var page = mapper.readTree(get(adminClient, "/api/admin/orders?search=" + search + "&status=OPEN").body());
            assertEquals(1, page.get("total").asInt(), search + " " + page);
            assertEquals("+96599991234", page.get("items").get(0).get("customerPhone").asText());
        }
        assertEquals(0, mapper.readTree(get(adminClient, "/api/admin/orders?search=buyer@example.com&status=CANCELLED").body())
                .get("total").asInt());
        assertEquals(0, mapper.readTree(get(adminClient, "/api/admin/orders?search=buyer@example.com&mine=true").body())
                .get("total").asInt(), "the order is not assigned to the administrator");
    }

    private HttpResponse<String> customerLogin(HttpClient client, String identifier, String password) throws Exception {
        return post(client, "/api/customer/session",
                "{\"identifier\":\"" + identifier + "\",\"password\":\"" + password + "\"}");
    }

    private boolean reminderContains(HttpClient client, String orderId) throws Exception {
        var response = get(client, "/api/admin/order-reminders");
        assertEquals(200, response.statusCode(), response.body());
        return JsonMapper.builder().build().readTree(response.body()).get("items").toString().contains(orderId);
    }

    private HttpResponse<String> checkout(HttpClient client, String cartId, String key, String json) throws Exception {
        var token = JsonMapper.builder().build().readTree(get(client, "/api/session/csrf").body());
        return client.send(HttpRequest.newBuilder(uri("/api/carts/" + cartId + "/checkout"))
                .header("Content-Type", "application/json")
                .header("Idempotency-Key", key)
                .header(token.get("headerName").asText(), token.get("token").asText())
                .POST(HttpRequest.BodyPublishers.ofString(json)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> checkoutUnchecked(HttpClient client, String cartId, String key, String json) {
        try {
            return checkout(client, cartId, key, json);
        } catch (Exception exception) {
            throw new CompletionException(exception);
        }
    }

    private HttpResponse<String> receipt(HttpClient client, String cartId, String key) throws Exception {
        return client.send(HttpRequest.newBuilder(uri("/api/carts/" + cartId + "/checkout-receipt"))
                .header("Idempotency-Key", key).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> postUnchecked(HttpClient client, String path, String json) {
        try {
            return post(client, path, json);
        } catch (Exception exception) {
            throw new CompletionException(exception);
        }
    }

    private HttpClient login(String email, String password) throws Exception {
        var client = HttpClient.newBuilder()
                .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        var token = JsonMapper.builder().build().readTree(get(client, "/api/session/csrf").body());
        var form = "username=" + URLEncoder.encode(email, StandardCharsets.UTF_8) + "&password="
                + URLEncoder.encode(password, StandardCharsets.UTF_8);
        var response = client.send(HttpRequest.newBuilder(uri("/api/admin/session"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header(token.get("headerName").asText(), token.get("token").asText())
                .POST(HttpRequest.BodyPublishers.ofString(form)).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(204, response.statusCode());
        return client;
    }

    private HttpResponse<String> put(HttpClient client, String path, String json) throws Exception {
        var token = JsonMapper.builder().build().readTree(get(client, "/api/session/csrf").body());
        return client.send(HttpRequest.newBuilder(uri(path))
                .header("Content-Type", "application/json")
                .header(token.get("headerName").asText(), token.get("token").asText())
                .PUT(HttpRequest.BodyPublishers.ofString(json)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(HttpClient client, String path, String json) throws Exception {
        var token = JsonMapper.builder().build().readTree(get(client, "/api/session/csrf").body());
        return client.send(HttpRequest.newBuilder(uri(path))
                .header("Content-Type", "application/json")
                .header(token.get("headerName").asText(), token.get("token").asText())
                .POST(HttpRequest.BodyPublishers.ofString(json)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> delete(HttpClient client, String path) throws Exception {
        var token = JsonMapper.builder().build().readTree(get(client, "/api/session/csrf").body());
        return client.send(HttpRequest.newBuilder(uri(path))
                .header(token.get("headerName").asText(), token.get("token").asText())
                .DELETE().build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> delete(HttpClient client, String path, String json) throws Exception {
        var token = JsonMapper.builder().build().readTree(get(client, "/api/session/csrf").body());
        return client.send(HttpRequest.newBuilder(uri(path))
                .header("Content-Type", "application/json")
                .header(token.get("headerName").asText(), token.get("token").asText())
                .method("DELETE", HttpRequest.BodyPublishers.ofString(json)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }
}
