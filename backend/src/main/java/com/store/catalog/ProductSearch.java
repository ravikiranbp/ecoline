package com.store.catalog;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import com.store.inventory.InventoryService;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Storefront product discovery: typo-tolerant search, filters, sorting, facet counts and search suggestions. Only
 * active products visible in the requested channel under active categories are returned.
 *
 * <p>Typo tolerance uses pg_trgm {@code strict_word_similarity} (whole-word trigram similarity, threshold 0.4) for
 * words of four or more letters, so "labtop" finds laptops while "cable" does not match "portable".
 */
@Service
class ProductSearch {
    record Filters(BigDecimal minPrice, BigDecimal maxPrice, List<String> brands, Integer minRating, boolean inStock,
                   Map<String, List<String>> attributes) {
        private static final BigDecimal MAX_PRICE = new BigDecimal("999999999.999");

        static Filters of(BigDecimal minPrice, BigDecimal maxPrice, List<String> brands, Integer minRating,
                          boolean inStock, List<String> attrs) {
            for (var price : new BigDecimal[] { minPrice, maxPrice }) {
                if (price != null && (price.signum() < 0 || price.compareTo(MAX_PRICE) > 0 || price.scale() > 3)) {
                    throw bad("Price filters must be between 0 and 999999999.999 with at most 3 decimals");
                }
            }
            if (minPrice != null && maxPrice != null && minPrice.compareTo(maxPrice) > 0) throw bad("minPrice exceeds maxPrice");
            if (minRating != null && (minRating < 1 || minRating > 5)) throw bad("minRating must be between 1 and 5");
            var cleanBrands = clean(brands, 20, 100, "brand");
            var grouped = new LinkedHashMap<String, List<String>>();
            for (var attr : clean(attrs, 20, 181, "attr")) {
                var separator = attr.indexOf(':');
                if (separator <= 0 || separator == attr.length() - 1) throw bad("attr must be formatted as Name:Value");
                grouped.computeIfAbsent(attr.substring(0, separator).trim(), key -> new ArrayList<>())
                        .add(attr.substring(separator + 1).trim());
            }
            return new Filters(minPrice, maxPrice, cleanBrands, minRating, inStock, grouped);
        }

        private static List<String> clean(List<String> values, int maxCount, int maxLength, String name) {
            if (values == null) return List.of();
            var cleaned = values.stream().map(String::trim).filter(value -> !value.isEmpty()).distinct().sorted().toList();
            if (cleaned.size() > maxCount || cleaned.stream().anyMatch(value -> value.length() > maxLength)) {
                throw bad("Too many or too long " + name + " filters");
            }
            return cleaned;
        }
    }

    record Query(ProductController.Channel channel, UUID categoryId, String search, ProductController.Sort sort,
                 Filters filters, int offset, int limit) {}
    record Count(String value, long count) {}
    record RatingCount(int minRating, long count) {}
    record AttributeFacet(String name, List<Count> values) {}
    record Facets(long total, String minPrice, String maxPrice, List<Count> brands, List<RatingCount> ratings,
                  Long inStock, List<AttributeFacet> attributes) {}

    private static final Pattern OFFSET = Pattern.compile("[0-9]{1,5}");
    private static final int MAX_OFFSET = 5000;
    private static final String SIMILARITY_THRESHOLD = "0.4";
    private static final int FUZZY_MIN_LENGTH = 4;
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final ProductService products;
    private final InventoryService inventory;

    ProductSearch(JdbcTemplate jdbc, ProductService products, InventoryService inventory) {
        this.jdbc = jdbc;
        this.named = new NamedParameterJdbcTemplate(jdbc);
        this.products = products;
        this.inventory = inventory;
    }

    /** Opaque cursor for sorted listings: the next offset. */
    static int offset(String after) {
        if (after == null || after.isBlank()) return 0;
        if (!OFFSET.matcher(after).matches() || Integer.parseInt(after) > MAX_OFFSET) throw bad("Invalid cursor");
        return Integer.parseInt(after);
    }

    @Transactional(readOnly = true)
    ProductController.ProductPage search(Query query) {
        var params = baseParams(query.channel(), query.categoryId(), query.search());
        var where = new StringBuilder("true");
        var filters = query.filters();
        var retail = query.channel() == ProductController.Channel.RETAIL;
        if (retail && filters.minPrice() != null) { where.append(" and b.price >= :minPrice"); params.addValue("minPrice", filters.minPrice()); }
        if (retail && filters.maxPrice() != null) { where.append(" and b.price <= :maxPrice"); params.addValue("maxPrice", filters.maxPrice()); }
        if (!filters.brands().isEmpty()) { where.append(" and b.brand in (:brands)"); params.addValue("brands", filters.brands()); }
        if (filters.minRating() != null) { where.append(" and b.rating_average >= :minRating"); params.addValue("minRating", filters.minRating()); }
        if (retail && filters.inStock()) inStockClause(where, params, "b.id");
        int index = 0;
        for (var attribute : filters.attributes().entrySet()) {
            where.append(" and exists (select 1 from product_attributes a where a.product_id = b.id and a.name = :an")
                    .append(index).append(" and a.value in (:av").append(index).append("))");
            params.addValue("an" + index, attribute.getKey()).addValue("av" + index, attribute.getValue());
            index++;
        }
        params.addValue("limit", query.limit() + 1).addValue("offset", query.offset());
        var ids = named.queryForList(base(query.search()) + "select b.id from base b where " + where
                + " order by " + order(query) + ", b.id limit :limit offset :offset", params, UUID.class);
        var more = ids.size() > query.limit();
        var page = more ? ids.subList(0, query.limit()) : ids;
        return new ProductController.ProductPage(load(page, query.channel()),
                more ? String.valueOf(query.offset() + query.limit()) : null);
    }

    @Transactional(readOnly = true)
    Facets facets(ProductController.Channel channel, UUID categoryId, String search) {
        var params = baseParams(channel, categoryId, search);
        var base = base(search);
        var retail = channel == ProductController.Channel.RETAIL;
        var summary = named.queryForMap(base + """
                select count(*) as total, min(price) as min_price, max(price) as max_price,
                       count(*) filter (where rating_average >= 4) as r4, count(*) filter (where rating_average >= 3) as r3,
                       count(*) filter (where rating_average >= 2) as r2, count(*) filter (where rating_average >= 1) as r1
                from base
                """, params);
        var brands = named.query(base + """
                select brand, count(*) from base where brand is not null group by brand order by count(*) desc, brand limit 20
                """, params, (rs, row) -> new Count(rs.getString(1), rs.getLong(2)));
        var ratings = new ArrayList<RatingCount>();
        for (int stars = 4; stars >= 1; stars--) {
            var count = ((Number) summary.get("r" + stars)).longValue();
            if (count > 0) ratings.add(new RatingCount(stars, count));
        }
        Long inStock = null;
        if (retail) {
            var where = new StringBuilder("true");
            inStockClause(where, params, "id");
            inStock = named.queryForObject(base + "select count(*) from base where " + where, params, Long.class);
        }
        var values = new LinkedHashMap<String, List<Count>>();
        named.query(base + """
                select a.name, a.value, count(*) from product_attributes a join base b on b.id = a.product_id
                group by a.name, a.value order by a.name, count(*) desc, a.value
                """, params, rs -> {
            values.computeIfAbsent(rs.getString(1), key -> new ArrayList<>()).add(new Count(rs.getString(2), rs.getLong(3)));
        });
        // Useful facets group products: 2-12 distinct values that are few (up to 4) or shared by 1.5+ products per
        // value on average (so unique values such as weights do not become long, single-product checkbox lists).
        var attributes = values.entrySet().stream()
                .filter(entry -> entry.getValue().size() >= 2 && entry.getValue().size() <= 12
                        && (entry.getValue().size() <= 4
                            || entry.getValue().stream().mapToLong(Count::count).sum() >= 1.5 * entry.getValue().size()))
                .sorted(Comparator.comparingLong((Map.Entry<String, List<Count>> entry) ->
                        entry.getValue().stream().mapToLong(Count::count).sum()).reversed().thenComparing(Map.Entry::getKey))
                .limit(6).map(entry -> new AttributeFacet(entry.getKey(), List.copyOf(entry.getValue()))).toList();
        return new Facets(((Number) summary.get("total")).longValue(),
                retail ? money(summary.get("min_price")) : null, retail ? money(summary.get("max_price")) : null,
                List.copyOf(brands), List.copyOf(ratings), inStock, attributes);
    }

    @Transactional(readOnly = true)
    List<String> suggestions(ProductController.Channel channel, String q) {
        var term = q.toLowerCase(java.util.Locale.ROOT);
        if (term.length() < 2) return List.of();
        similarityThreshold();
        return named.queryForList("""
                with recursive visible_categories as (
                    select id, parent_id from categories where parent_id is null and active
                    union all
                    select c.id, c.parent_id from categories c join visible_categories p on c.parent_id = p.id where c.active
                )
                select term from (
                    select c.name as term, strict_word_similarity(:q, lower(c.name)) as score, 1 as kind
                    from categories c where c.id in (select id from visible_categories)
                      and (position(:q in lower(c.name)) > 0 or (:fuzzy and :q <<% lower(c.name)))
                    union all
                    select p.brand, strict_word_similarity(:q, lower(p.brand)), 2 from products p
                    where p.brand is not null and p.active and p.storefront_channel in (:channel, 'BOTH')
                      and (position(:q in lower(p.brand)) > 0 or (:fuzzy and :q <<% lower(p.brand)))
                    union all
                    select p.name, case when position(:q in lower(p.name)) > 0 then 1.0
                                        else strict_word_similarity(:q, lower(p.name)) end, 3
                    from products p join visible_categories v on v.id = p.category_id
                    where p.active and p.storefront_channel in (:channel, 'BOTH')
                      and (position(:q in lower(p.name)) > 0 or (:fuzzy and :q <<% lower(p.name)))
                ) t
                group by term order by max(score) desc, min(kind), length(term) limit 8
                """, new MapSqlParameterSource("q", term).addValue("channel", channel.name())
                .addValue("fuzzy", term.length() >= FUZZY_MIN_LENGTH), String.class);
    }

    private MapSqlParameterSource baseParams(ProductController.Channel channel, UUID categoryId, String search) {
        var term = search.toLowerCase(java.util.Locale.ROOT);
        var params = new MapSqlParameterSource("channel", channel.name()).addValue("categoryId", categoryId)
                .addValue("q", term);
        var words = term.isEmpty() ? new String[0] : term.split("\\s+");
        for (int i = 0; i < Math.min(words.length, 6); i++) params.addValue("w" + i, words[i]);
        if (!term.isEmpty()) similarityThreshold();
        return params;
    }

    /** Shared CTE: visible products with price, rating, popularity and relevance; filtered by category and search. */
    private static String base(String search) {
        var term = search.toLowerCase(java.util.Locale.ROOT);
        var relevance = "0";
        var match = "true";
        if (!term.isEmpty()) {
            relevance = "greatest(case when position(:q in lower(p.name)) > 0 then 1.0 else 0 end,"
                    + " strict_word_similarity(:q, lower(p.name)))";
            // Every word must appear in the name, SKU or brand, or (4+ letters) closely match a word of the name.
            var words = term.split("\\s+");
            var allWords = new StringBuilder();
            for (int i = 0; i < Math.min(words.length, 6); i++) {
                allWords.append(i == 0 ? "" : " and ").append("(position(:w").append(i)
                        .append(" in lower(p.name || ' ' || p.sku || ' ' || coalesce(p.brand, ''))) > 0");
                if (words[i].length() >= FUZZY_MIN_LENGTH) allWords.append(" or :w").append(i).append(" <<% lower(p.name)");
                allWords.append(")");
            }
            match = "(position(:q in lower(p.name)) > 0 or position(:q in lower(p.sku)) > 0"
                    + " or position(:q in lower(coalesce(p.brand, ''))) > 0 or (" + allWords + "))";
        }
        return """
                with recursive visible_categories as (
                    select id, parent_id from categories where parent_id is null and active
                    union all
                    select c.id, c.parent_id from categories c join visible_categories p on c.parent_id = p.id where c.active
                ), subtree as (
                    select id from visible_categories where id = cast(:categoryId as uuid)
                    union all
                    select c.id from visible_categories c join subtree s on c.parent_id = s.id
                ), base as (
                    select p.id, p.brand, p.created_at,
                           discounted_unit_price(p.id, :channel, rp.unit_price) as price, m.rating_average,
                           coalesce(m.rating_count, 0) as rating_count, coalesce(m.sold_30d, 0) as sold,
                           coalesce(m.best_seller, false) as best_seller, %s as relevance
                    from products p join visible_categories c on c.id = p.category_id
                    left join product_prices rp on rp.product_id = p.id and rp.channel = :channel and rp.min_quantity = 1
                    left join product_metrics m on m.product_id = p.id
                    where p.active and p.storefront_channel in (:channel, 'BOTH')
                      and (cast(:categoryId as uuid) is null or p.category_id in (select id from subtree))
                      and %s
                )
                """.formatted(relevance, match);
    }

    private static String order(Query query) {
        var retail = query.channel() == ProductController.Channel.RETAIL;
        var featured = (query.search().isEmpty() ? "" : "b.relevance desc, ")
                + "b.best_seller desc, b.sold desc, b.rating_average desc nulls last, b.created_at desc";
        return switch (query.sort()) {
            case RELEVANCE -> query.search().isEmpty() ? featured : "b.relevance desc, b.sold desc";
            case PRICE_ASC -> retail ? "b.price asc nulls last" : featured;
            case PRICE_DESC -> retail ? "b.price desc nulls last" : featured;
            case RATING -> "b.rating_average desc nulls last, b.rating_count desc";
            case NEWEST -> "b.created_at desc";
            case BEST_SELLING -> "b.sold desc, b.rating_average desc nulls last";
            case FEATURED -> featured;
        };
    }

    private void inStockClause(StringBuilder where, MapSqlParameterSource params, String column) {
        var stock = inventory.inStockProducts();
        if (stock.isEmpty()) { where.append(" and false"); return; }
        where.append(" and ").append(column).append(" in (:stockIds)");
        params.addValue("stockIds", stock);
    }

    private void similarityThreshold() {
        jdbc.queryForObject("select set_config('pg_trgm.strict_word_similarity_threshold', ?, true)", String.class,
                SIMILARITY_THRESHOLD);
    }

    private List<ProductController.ProductView> load(List<UUID> ids, ProductController.Channel channel) {
        if (ids.isEmpty()) return List.of();
        var rows = named.query("select * from products where id in (:ids)", new MapSqlParameterSource("ids", ids),
                ProductService.ROW);
        var byId = new java.util.HashMap<UUID, ProductService.Row>();
        rows.forEach(row -> byId.put(row.id(), row));
        return products.views(ids.stream().map(byId::get).filter(java.util.Objects::nonNull).toList(), channel);
    }

    private static String money(Object value) {
        return value == null ? null : ((BigDecimal) value).setScale(3).toPlainString();
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
