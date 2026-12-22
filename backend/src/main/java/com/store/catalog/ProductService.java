package com.store.catalog;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.store.inventory.InventoryService;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class ProductService {
    record Row(UUID id, UUID categoryId, String sku, String name, String brand, String description,
               String specifications, boolean active, ProductController.Visibility channel, long version) {}
    static final RowMapper<Row> ROW = (rs, row) -> new Row(
            rs.getObject("id", UUID.class), rs.getObject("category_id", UUID.class),
            rs.getString("sku"), rs.getString("name"), rs.getString("brand"), rs.getString("description"),
            rs.getString("specifications"), rs.getBoolean("active"),
            ProductController.Visibility.valueOf(rs.getString("storefront_channel")), rs.getLong("version"));
    private final JdbcTemplate jdbc;
    private final InventoryService inventory;
    private final DiscoveryProperties discovery;

    ProductService(JdbcTemplate jdbc, InventoryService inventory, DiscoveryProperties discovery) {
        this.jdbc = jdbc;
        this.inventory = inventory;
        this.discovery = discovery;
    }

    @Transactional(readOnly = true)
    ProductController.ProductPage list(ProductController.Channel channel, UUID categoryId, String search,
                                       UUID after, int limit, boolean admin) {
        if (search.length() > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Search exceeds 100 characters");
        }
        var rows = jdbc.query("""
                with recursive visible_categories as (
                    select id, parent_id from categories where parent_id is null and (? or active)
                    union all
                    select c.id, c.parent_id from categories c
                    join visible_categories p on c.parent_id = p.id where (? or c.active)
                ), subtree as (
                    select id from visible_categories where id = ?::uuid
                    union all
                    select c.id from visible_categories c join subtree p on c.parent_id = p.id
                )
                select p.* from products p join visible_categories c on c.id = p.category_id
                where (? or (p.active and p.storefront_channel in (?, 'BOTH')))
                  and (?::uuid is null or p.category_id in (select id from subtree))
                  and (?::uuid is null or p.id > ?::uuid)
                  and (position(lower(?) in lower(p.name)) > 0 or position(lower(?) in lower(p.sku)) > 0)
                order by p.id limit ?
                """, ROW, admin, admin, categoryId, admin, channel.name(), categoryId,
                after, after, search.trim(), search.trim(), limit + 1);
        var more = rows.size() > limit;
        var page = more ? rows.subList(0, limit) : rows;
        return new ProductController.ProductPage(views(page, admin ? null : channel),
                more ? page.getLast().id().toString() : null);
    }

    @Transactional(readOnly = true)
    ProductController.ProductView publicProduct(UUID id, ProductController.Channel channel) {
        return availablePublicProduct(id, channel)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found"));
    }

    @Transactional(readOnly = true)
    Optional<ProductController.ProductView> availablePublicProduct(UUID id, ProductController.Channel channel) {
        var rows = jdbc.query("""
                with recursive visible as (
                    select id from categories where parent_id is null and active
                    union all
                    select c.id from categories c join visible p on c.parent_id = p.id where c.active
                )
                select p.* from products p join visible c on c.id = p.category_id
                where p.id = ? and p.active and p.storefront_channel in (?, 'BOTH')
                """, ROW, id, channel.name());
        return rows.isEmpty() ? Optional.empty() : Optional.of(view(rows.getFirst(), channel));
    }

    @Transactional(readOnly = true)
    ProductController.ProductView adminProduct(UUID id) {
        return find(id);
    }

    @Transactional
    ProductController.ProductView create(ProductController.ProductRequest request) {
        validatePrices(request);
        validateCategory(request.categoryId());
        var id = UUID.randomUUID();
        jdbc.update("""
                insert into products
                  (id, category_id, sku, name, brand, description, specifications, active, storefront_channel)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, request.categoryId(), request.sku().trim(), request.name().trim(), brand(request),
                request.description(), request.specifications(), request.active(), request.storefrontChannel().name());
        savePrices(id, request.prices());
        saveAttributes(id, request.specifications());
        return find(id);
    }

    @Transactional
    ProductController.ProductView update(UUID id, ProductController.ProductRequest request) {
        if (request.version() == null || request.version() < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A valid version is required");
        }
        validatePrices(request);
        validateCategory(request.categoryId());
        var changed = jdbc.update("""
                update products set category_id = ?, sku = ?, name = ?, brand = ?, description = ?,
                    specifications = ?, active = ?, storefront_channel = ?, version = version + 1,
                    updated_at = now() where id = ? and version = ?
                """, request.categoryId(), request.sku().trim(), request.name().trim(), brand(request),
                request.description(), request.specifications(), request.active(),
                request.storefrontChannel().name(), id, request.version());
        if (changed == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "Product changed or no longer exists");
        jdbc.update("delete from product_prices where product_id = ?", id);
        savePrices(id, request.prices());
        saveAttributes(id, request.specifications());
        return find(id);
    }

    private static String brand(ProductController.ProductRequest request) {
        return request.brand() == null || request.brand().isBlank() ? null : request.brand().trim();
    }

    /** Filterable attributes from "Key: value" specification lines (first occurrence of a key wins). */
    static java.util.Map<String, String> attributes(String specifications) {
        var attributes = new java.util.LinkedHashMap<String, String>();
        for (var line : specifications.split("\\r?\\n")) {
            var separator = line.indexOf(':');
            if (separator <= 0) continue;
            var name = line.substring(0, separator).trim();
            var value = line.substring(separator + 1).trim();
            if (!name.isEmpty() && name.length() <= 60 && !value.isEmpty() && value.length() <= 120) {
                attributes.putIfAbsent(name, value);
            }
        }
        return attributes;
    }

    private void saveAttributes(UUID id, String specifications) {
        jdbc.update("delete from product_attributes where product_id = ?", id);
        var rows = attributes(specifications).entrySet().stream()
                .map(entry -> new Object[] { id, entry.getKey(), entry.getValue() }).toList();
        if (!rows.isEmpty()) jdbc.batchUpdate("insert into product_attributes (product_id, name, value) values (?, ?, ?)", rows);
    }

    private void validatePrices(ProductController.ProductRequest request) {
        var keys = new HashSet<String>();
        for (var price : request.prices()) {
            if (!keys.add(price.channel().name() + ":" + price.minQuantity())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Duplicate price tier");
            }
        }
        if ((request.storefrontChannel() != ProductController.Visibility.CORPORATE && !keys.contains("RETAIL:1"))
                || (request.storefrontChannel() != ProductController.Visibility.RETAIL && !keys.contains("CORPORATE:1"))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A quantity-one price is required for each channel");
        }
    }

    private void savePrices(UUID id, List<ProductController.PriceRequest> prices) {
        for (var price : prices) {
            jdbc.update("insert into product_prices (product_id, channel, min_quantity, unit_price) values (?, ?, ?, ?)",
                    id, price.channel().name(), price.minQuantity(), new BigDecimal(price.unitPrice()));
        }
    }

    private void validateCategory(UUID id) {
        if (!Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from categories where id = ?)",
                Boolean.class, id))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Category not found");
        }
    }

    private ProductController.ProductView find(UUID id) {
        return jdbc.query("select * from products where id = ?", ROW, id).stream().findFirst()
                .map(row -> view(row, null))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found"));
    }

    private ProductController.ProductView view(Row row, ProductController.Channel channel) {
        return views(List.of(row), channel).getFirst();
    }

    List<ProductController.ProductView> views(List<Row> rows, ProductController.Channel channel) {
        if (rows.isEmpty()) return List.of();
        var params = new MapSqlParameterSource()
                .addValue("ids", rows.stream().map(Row::id).toList())
                .addValue("channel", channel == null ? null : channel.name())
                .addValue("admin", channel == null);
        var named = new NamedParameterJdbcTemplate(jdbc);
        var prices = new HashMap<UUID, List<ProductController.Price>>();
        if (channel != ProductController.Channel.CORPORATE) {
            named.query("""
                    select pp.product_id, pp.channel, pp.min_quantity, pp.unit_price,
                           case when :admin then null else b.unit_price end as discounted, b.label
                    from product_prices pp
                    left join lateral best_price_discount(pp.product_id, pp.channel, pp.unit_price) b on not :admin
                    where pp.product_id in (:ids) and (cast(:channel as varchar) is null or pp.channel = :channel)
                    order by pp.channel, pp.min_quantity
                    """, params, rs -> {
                var id = rs.getObject("product_id", UUID.class);
                var list = rs.getBigDecimal("unit_price").setScale(3);
                var discounted = rs.getBigDecimal("discounted");
                prices.computeIfAbsent(id, key -> new ArrayList<>()).add(discounted == null
                        ? new ProductController.Price(ProductController.Channel.valueOf(rs.getString("channel")),
                                rs.getInt("min_quantity"), list.toPlainString(), null, null)
                        : new ProductController.Price(ProductController.Channel.valueOf(rs.getString("channel")),
                                rs.getInt("min_quantity"), discounted.setScale(3).toPlainString(), list.toPlainString(),
                                rs.getString("label")));
            });
        }
        var images = new HashMap<UUID, List<ProductController.Image>>();
        named.query("""
                select product_id, id, alt_text, sort_order, active from product_images
                where product_id in (:ids) and (:admin or active) order by sort_order, id
                """, params, rs -> {
            var id = rs.getObject("product_id", UUID.class);
            images.computeIfAbsent(id, key -> new ArrayList<>()).add(
                    new ProductController.Image(rs.getObject("id", UUID.class), rs.getString("alt_text"),
                            rs.getInt("sort_order"), rs.getBoolean("active")));
        });
        var stock = channel == ProductController.Channel.RETAIL
                ? inventory.inStock(rows.stream().map(Row::id).toList()) : java.util.Map.<UUID, Boolean>of();
        var metrics = new HashMap<UUID, ProductController.Signals>();
        named.query("select product_id, rating_average, sold_30d, best_seller from product_metrics where product_id in (:ids)",
                params, rs -> {
            var rating = rs.getBigDecimal("rating_average");
            var sold = rs.getInt("sold_30d");
            metrics.put(rs.getObject("product_id", UUID.class), new ProductController.Signals(
                    rating == null ? null : rating.toPlainString(), rs.getBoolean("best_seller"), boughtBadge(sold)));
        });
        return rows.stream().map(row -> {
            var signals = metrics.getOrDefault(row.id(), ProductController.Signals.NONE);
            return new ProductController.ProductView(row.id(), row.categoryId(), row.sku(),
                row.name(), row.brand(), row.description(), row.specifications(), row.active(), row.channel(), row.version(),
                prices.getOrDefault(row.id(), List.of()), images.getOrDefault(row.id(), List.of()),
                channel == ProductController.Channel.RETAIL ? stock.getOrDefault(row.id(), false) : null,
                signals.rating(), signals.bestSeller(), signals.boughtLastMonth());
        }).toList();
    }

    /** Rounded-down "N+ bought in past month" threshold (10, 50, 100, 500, 1000...), or null below the minimum. */
    Integer boughtBadge(int sold) {
        if (sold < discovery.popularMinOrders()) return null;
        int[] steps = { 10, 50, 100, 500, 1000, 5000, 10000 };
        int badge = discovery.popularMinOrders();
        for (var step : steps) if (sold >= step && step >= badge) badge = step;
        return badge;
    }
}
