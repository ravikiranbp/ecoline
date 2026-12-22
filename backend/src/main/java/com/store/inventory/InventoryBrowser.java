package com.store.inventory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Staff inventory list: search, category (with subcategories), stock filters, sorting, paging and filter counts. */
@Service
class InventoryBrowser {
    /** OUT: nothing sellable online; LOW: at or below the product's low-stock level; IN: above it. */
    enum Level { OUT, LOW, IN }
    enum Filter { ALL, OUT, LOW, IN, RESERVED, HELD_BACK, INACTIVE }
    enum Sort { CATEGORY, NAME, SELLABLE_ASC, SELLABLE_DESC, UPDATED }

    record Item(UUID productId, String sku, String name, boolean active, UUID categoryId, String categoryName,
                long onHand, long reserved, long available, long onlineBuffer, long sellable, int lowStockThreshold,
                Integer customThreshold, Level level, Instant updatedAt, String managedBy) {
        Item managedBy(String system) {
            return new Item(productId, sku, name, active, categoryId, categoryName, onHand, reserved, available,
                    onlineBuffer, sellable, lowStockThreshold, customThreshold, level, updatedAt, system);
        }
    }
    record Page(List<Item> items, long total, String nextCursor) {}
    record Counts(long all, long out, long low, long in, long reserved, long heldBack, long inactive) {}
    /** Category with the number of matching products in it and all its subcategories. */
    record CategoryCount(UUID id, UUID parentId, String name, String path, long count) {}
    record Summary(Counts counts, List<CategoryCount> categories, int defaultLowStockThreshold) {}
    record Query(String search, UUID categoryId, Filter filter, Sort sort, int offset, int limit) {}

    static final int PAGE_SIZE = 50;
    private static final int MAX_OFFSET = 10_000;
    private static final String BASE = """
            with recursive subtree as (
                select id from categories where id = cast(:categoryId as uuid)
                union all
                select c.id from categories c join subtree s on c.parent_id = s.id
            ), rows as (
                select p.id, p.sku, p.name, p.active, p.category_id, c.name as category_name,
                       coalesce(i.on_hand_qty, 0) as on_hand, coalesce(i.reserved_qty, 0) as reserved,
                       coalesce(i.online_buffer, 0) as buffer,
                       greatest(coalesce(i.on_hand_qty, 0) - coalesce(i.reserved_qty, 0) - coalesce(i.online_buffer, 0), 0)
                           as sellable,
                       coalesce(i.low_stock_threshold, :defaultThreshold) as threshold,
                       i.low_stock_threshold as custom_threshold, i.updated_at
                from products p join categories c on c.id = p.category_id
                left join inventory i on i.product_id = p.id
                where (cast(:categoryId as uuid) is null or p.category_id in (select id from subtree))
                  and (cast(:productId as uuid) is null or p.id = cast(:productId as uuid))
                  and (:q = '' or position(:q in lower(p.name || ' ' || p.sku || ' ' || coalesce(p.brand, ''))) > 0)
            ), levelled as (
                select r.*, case when sellable = 0 then 'OUT' when sellable <= threshold then 'LOW' else 'IN' end as level
                from rows r
            )
            """;
    private static final RowMapper<Item> ITEM = (rs, row) -> new Item(rs.getObject("id", UUID.class), rs.getString("sku"),
            rs.getString("name"), rs.getBoolean("active"), rs.getObject("category_id", UUID.class),
            rs.getString("category_name"), rs.getLong("on_hand"), rs.getLong("reserved"),
            rs.getLong("on_hand") - rs.getLong("reserved"), rs.getLong("buffer"), rs.getLong("sellable"),
            rs.getInt("threshold"), (Integer) rs.getObject("custom_threshold"), Level.valueOf(rs.getString("level")),
            rs.getTimestamp("updated_at") == null ? null : rs.getTimestamp("updated_at").toInstant(), null);

    private final NamedParameterJdbcTemplate jdbc;
    private final InventoryProperties properties;
    private final List<StockAuthority> authorities;

    InventoryBrowser(JdbcTemplate jdbc, InventoryProperties properties, List<StockAuthority> authorities) {
        this.jdbc = new NamedParameterJdbcTemplate(jdbc);
        this.properties = properties;
        this.authorities = List.copyOf(authorities);
    }

    static int offset(String cursor) {
        if (cursor == null || cursor.isBlank()) return 0;
        if (!cursor.matches("[0-9]{1,5}") || Integer.parseInt(cursor) > MAX_OFFSET) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid cursor");
        }
        return Integer.parseInt(cursor);
    }

    @Transactional(readOnly = true)
    Page list(Query query) {
        var params = params(query.search(), query.categoryId()).addValue("limit", query.limit() + 1)
                .addValue("offset", query.offset());
        var rows = jdbc.query(BASE + """
                select l.*, count(*) over () as total from levelled l
                where %s
                order by %s
                limit :limit offset :offset
                """.formatted(where(query.filter()), order(query.sort())), params, (rs, row) -> Map.entry(ITEM.mapRow(rs, row),
                rs.getLong("total")));
        var total = rows.isEmpty() ? count(query) : rows.getFirst().getValue();
        var more = rows.size() > query.limit();
        var items = withManagedBy(rows.subList(0, more ? query.limit() : rows.size()).stream().map(Map.Entry::getKey).toList());
        return new Page(items, total, more ? Integer.toString(query.offset() + query.limit()) : null);
    }

    @Transactional(readOnly = true)
    Item item(UUID productId) {
        var rows = jdbc.query(BASE + "select * from levelled", params("", null).addValue("productId", productId), ITEM);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found");
        return withManagedBy(rows).getFirst();
    }

    /** Filter counts for the current search and category, plus per-category counts for the current search. */
    @Transactional(readOnly = true)
    Summary summary(String search, UUID categoryId) {
        var counts = jdbc.queryForObject(BASE + """
                select count(*) as all_count,
                       count(*) filter (where active and level = 'OUT') as out_count,
                       count(*) filter (where active and level = 'LOW') as low_count,
                       count(*) filter (where active and level = 'IN') as in_count,
                       count(*) filter (where reserved > 0) as reserved_count,
                       count(*) filter (where buffer > 0) as held_count,
                       count(*) filter (where not active) as inactive_count
                from levelled
                """, params(search, categoryId), (rs, row) -> new Counts(rs.getLong("all_count"), rs.getLong("out_count"),
                rs.getLong("low_count"), rs.getLong("in_count"), rs.getLong("reserved_count"), rs.getLong("held_count"),
                rs.getLong("inactive_count")));
        record Category(UUID id, UUID parentId, String name, int sortOrder, long direct) {}
        var categories = jdbc.query("""
                select c.id, c.parent_id, c.name, c.sort_order, count(p.id) as direct
                from categories c left join products p on p.category_id = c.id
                    and (:q = '' or position(:q in lower(p.name || ' ' || p.sku || ' ' || coalesce(p.brand, ''))) > 0)
                group by c.id order by c.sort_order, c.name
                """, params(search, null), (rs, row) -> new Category(rs.getObject("id", UUID.class),
                rs.getObject("parent_id", UUID.class), rs.getString("name"), rs.getInt("sort_order"), rs.getLong("direct")));
        var children = new HashMap<UUID, List<Category>>();
        for (var category : categories) children.computeIfAbsent(category.parentId(), key -> new ArrayList<>()).add(category);
        var result = new ArrayList<CategoryCount>();
        // Depth-first so each category is followed by its subcategories; counts include all descendants.
        class Walker {
            long walk(UUID parent, String prefix) {
                long sum = 0;
                for (var category : children.getOrDefault(parent, List.of())) {
                    var path = prefix.isEmpty() ? category.name() : prefix + " › " + category.name();
                    var index = result.size();
                    result.add(null);
                    var total = category.direct() + walk(category.id(), path);
                    result.set(index, new CategoryCount(category.id(), category.parentId(), category.name(), path, total));
                    sum += total;
                }
                return sum;
            }
        }
        new Walker().walk(null, "");
        return new Summary(counts, List.copyOf(result), properties.lowStockThreshold());
    }

    private long count(Query query) {
        var total = jdbc.queryForObject(BASE + "select count(*) from levelled where " + where(query.filter()),
                params(query.search(), query.categoryId()), Long.class);
        return total == null ? 0 : total;
    }

    private MapSqlParameterSource params(String search, UUID categoryId) {
        var q = search == null ? "" : search.trim().toLowerCase(Locale.ROOT);
        if (q.length() > 100) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Search exceeds 100 characters");
        return new MapSqlParameterSource("q", q).addValue("categoryId", categoryId).addValue("productId", null)
                .addValue("defaultThreshold", properties.lowStockThreshold());
    }

    private static String where(Filter filter) {
        return switch (filter) {
            case ALL -> "true";
            case OUT -> "active and level = 'OUT'";
            case LOW -> "active and level = 'LOW'";
            case IN -> "active and level = 'IN'";
            case RESERVED -> "reserved > 0";
            case HELD_BACK -> "buffer > 0";
            case INACTIVE -> "not active";
        };
    }

    private static String order(Sort sort) {
        return switch (sort) {
            case CATEGORY -> "lower(category_name), category_id, lower(name), id";
            case NAME -> "lower(name), id";
            case SELLABLE_ASC -> "sellable, lower(name), id";
            case SELLABLE_DESC -> "sellable desc, lower(name), id";
            case UPDATED -> "updated_at desc nulls last, lower(name), id";
        };
    }

    private List<Item> withManagedBy(List<Item> items) {
        if (authorities.isEmpty() || items.isEmpty()) return items;
        Collection<UUID> ids = items.stream().map(Item::productId).toList();
        var managed = new HashMap<UUID, String>();
        for (var authority : authorities) {
            for (var id : authority.managedProducts(ids)) managed.putIfAbsent(id, authority.systemName());
        }
        return items.stream().map(item -> item.managedBy(managed.get(item.productId()))).toList();
    }
}
