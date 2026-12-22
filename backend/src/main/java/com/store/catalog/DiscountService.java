package com.store.catalog;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.store.audit.AuditWriter;
import com.store.identity.StaffIdentity;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Staff-maintained discounts; the storefront price is the lowest price produced by any running rule. */
@Service
class DiscountService {
    private static final RowMapper<DiscountController.Discount> DISCOUNT = (rs, row) -> new DiscountController.Discount(
            rs.getObject("id", UUID.class), DiscountController.Scope.valueOf(rs.getString("scope")),
            rs.getObject("product_id", UUID.class), rs.getString("product_name"),
            rs.getObject("category_id", UUID.class), rs.getString("category_name"),
            DiscountController.Channel.valueOf(rs.getString("channel")), DiscountController.Kind.valueOf(rs.getString("kind")),
            rs.getBigDecimal("value").setScale(3).toPlainString(), rs.getString("label"),
            rs.getObject("starts_at", OffsetDateTime.class), rs.getObject("ends_at", OffsetDateTime.class),
            rs.getBoolean("active"), DiscountController.Status.valueOf(rs.getString("status")), rs.getLong("version"));
    private static final String SELECT = """
            select d.*, p.name as product_name, c.name as category_name,
                   case when not d.active then 'PAUSED'
                        when d.ends_at is not null and d.ends_at <= now() then 'ENDED'
                        when d.starts_at is not null and d.starts_at > now() then 'SCHEDULED'
                        else 'RUNNING' end as status
            from price_discounts d
            left join products p on p.id = d.product_id
            left join categories c on c.id = d.category_id
            """;
    private final JdbcTemplate jdbc;
    private final AuditWriter audit;
    private final StaffIdentity identities;

    DiscountService(JdbcTemplate jdbc, AuditWriter audit, StaffIdentity identities) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.identities = identities;
    }

    /** All discounts, or only those that can apply to one product (its own plus its category ancestors'). */
    @Transactional(readOnly = true)
    List<DiscountController.Discount> list(UUID appliesTo) {
        if (appliesTo == null) {
            return jdbc.query(SELECT + " order by d.active desc, coalesce(d.ends_at, 'infinity') desc, d.created_at desc limit 500",
                    DISCOUNT);
        }
        return jdbc.query("""
                with recursive ancestors as (
                    select c.id, c.parent_id from products p join categories c on c.id = p.category_id where p.id = ?
                    union all
                    select c.id, c.parent_id from categories c join ancestors a on c.id = a.parent_id
                )
                """ + SELECT + """
                where d.product_id = ? or d.category_id in (select id from ancestors)
                order by d.scope desc, d.created_at desc
                """, DISCOUNT, appliesTo, appliesTo);
    }

    /** List price and current storefront price for every tier of a product, after running discounts. */
    @Transactional(readOnly = true)
    List<DiscountController.TierPrice> pricing(UUID productId) {
        exists("products", productId, "Product not found");
        return jdbc.query("""
                select pp.channel, pp.min_quantity, pp.unit_price, b.unit_price as discounted, b.label
                from product_prices pp
                left join lateral best_price_discount(pp.product_id, pp.channel, pp.unit_price) b on true
                where pp.product_id = ? order by pp.channel desc, pp.min_quantity
                """, (rs, row) -> {
            var list = rs.getBigDecimal("unit_price").setScale(3);
            var discounted = rs.getBigDecimal("discounted");
            return new DiscountController.TierPrice(ProductController.Channel.valueOf(rs.getString("channel")),
                    rs.getInt("min_quantity"), list.toPlainString(),
                    (discounted == null ? list : discounted.setScale(3)).toPlainString(), rs.getString("label"));
        }, productId);
    }

    @Transactional
    DiscountController.Discount create(DiscountController.DiscountRequest request, Authentication authentication) {
        var actor = identities.actor(authentication);
        validate(request);
        var id = UUID.randomUUID();
        jdbc.update("""
                insert into price_discounts (id, scope, product_id, category_id, channel, kind, value, label,
                    starts_at, ends_at, active, created_by)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, request.scope().name(), productId(request), categoryId(request), request.channel().name(),
                request.kind().name(), new BigDecimal(request.value()), label(request), request.startsAt(),
                request.endsAt(), request.active(), actor.id());
        audit.discountChanged(actor.id(), actor.role(), id, "DISCOUNT_CREATED", null, snapshot(id));
        return find(id);
    }

    @Transactional
    DiscountController.Discount update(UUID id, DiscountController.DiscountRequest request, Authentication authentication) {
        var actor = identities.actor(authentication);
        if (request.version() == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A version is required");
        validate(request);
        var before = snapshot(id);
        var changed = jdbc.update("""
                update price_discounts set scope = ?, product_id = ?, category_id = ?, channel = ?, kind = ?, value = ?,
                    label = ?, starts_at = ?, ends_at = ?, active = ?, version = version + 1, updated_at = now()
                where id = ? and version = ?
                """, request.scope().name(), productId(request), categoryId(request), request.channel().name(),
                request.kind().name(), new BigDecimal(request.value()), label(request), request.startsAt(),
                request.endsAt(), request.active(), id, request.version());
        if (changed == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "Discount changed or no longer exists");
        audit.discountChanged(actor.id(), actor.role(), id, "DISCOUNT_UPDATED", before, snapshot(id));
        return find(id);
    }

    @Transactional
    void delete(UUID id, Authentication authentication) {
        var actor = identities.actor(authentication);
        var before = snapshot(id);
        jdbc.update("delete from price_discounts where id = ?", id);
        audit.discountChanged(actor.id(), actor.role(), id, "DISCOUNT_DELETED", before, null);
    }

    private void validate(DiscountController.DiscountRequest request) {
        var errors = new ArrayList<String>();
        if (request.scope() == DiscountController.Scope.PRODUCT && request.productId() == null) errors.add("Choose a product");
        if (request.scope() == DiscountController.Scope.CATEGORY && request.categoryId() == null) errors.add("Choose a category");
        var value = new BigDecimal(request.value());
        if (value.signum() <= 0) errors.add("The discount must be greater than zero");
        if (request.kind() == DiscountController.Kind.PERCENT && value.compareTo(BigDecimal.valueOf(100)) > 0) {
            errors.add("A percentage discount cannot exceed 100");
        }
        if (request.startsAt() != null && request.endsAt() != null && !request.endsAt().isAfter(request.startsAt())) {
            errors.add("The end must be after the start");
        }
        if (!errors.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, String.join(". ", errors));
        if (request.scope() == DiscountController.Scope.PRODUCT) exists("products", request.productId(), "Product not found");
        else exists("categories", request.categoryId(), "Category not found");
    }

    private void exists(String table, UUID id, String message) {
        if (!Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from " + table + " where id = ?)", Boolean.class, id))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
        }
    }

    private static UUID productId(DiscountController.DiscountRequest request) {
        return request.scope() == DiscountController.Scope.PRODUCT ? request.productId() : null;
    }

    private static UUID categoryId(DiscountController.DiscountRequest request) {
        return request.scope() == DiscountController.Scope.CATEGORY ? request.categoryId() : null;
    }

    private static String label(DiscountController.DiscountRequest request) {
        return request.label() == null || request.label().isBlank() ? null : request.label().trim();
    }

    private String snapshot(UUID id) {
        return jdbc.query("""
                select (to_jsonb(d) - 'created_at' - 'updated_at' - 'created_by')::text
                from price_discounts d where id = ? for update
                """, (rs, row) -> rs.getString(1), id).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Discount not found"));
    }

    private DiscountController.Discount find(UUID id) {
        return jdbc.query(SELECT + " where d.id = ?", DISCOUNT, id).getFirst();
    }
}
