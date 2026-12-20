package com.store.catalog;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class CategoryService {
    private static final RowMapper<CategoryController.Category> CATEGORY = (rs, row) ->
            new CategoryController.Category(rs.getObject("id", UUID.class),
                    rs.getObject("parent_id", UUID.class), rs.getString("slug"), rs.getString("name"),
                    rs.getInt("sort_order"), rs.getBoolean("active"));
    private final JdbcTemplate jdbc;

    CategoryService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    List<CategoryController.Category> publicCategories() {
        return jdbc.query("""
                with recursive visible as (
                    select id, parent_id, slug, name, sort_order, active
                    from categories where parent_id is null and active
                    union all
                    select c.id, c.parent_id, c.slug, c.name, c.sort_order, c.active
                    from categories c join visible p on c.parent_id = p.id where c.active
                )
                select * from visible order by sort_order, name, id
                """, CATEGORY);
    }

    @Transactional(readOnly = true)
    List<CategoryController.Category> all() {
        return jdbc.query("""
                select id, parent_id, slug, name, sort_order, active
                from categories order by sort_order, name, id
                """, CATEGORY);
    }

    @Transactional
    CategoryController.Category create(CategoryController.CategoryRequest request) {
        lockTree();
        validateParent(null, request.parentId());
        var id = UUID.randomUUID();
        jdbc.update("""
                insert into categories (id, parent_id, slug, name, sort_order, active)
                values (?, ?, ?, ?, ?, ?)
                """, id, request.parentId(), request.slug(), request.name().trim(),
                request.sortOrder(), request.active());
        return find(id);
    }

    @Transactional
    CategoryController.Category update(UUID id, CategoryController.CategoryRequest request) {
        lockTree();
        find(id);
        validateParent(id, request.parentId());
        jdbc.update("""
                update categories set parent_id = ?, slug = ?, name = ?, sort_order = ?,
                    active = ?, updated_at = now() where id = ?
                """, request.parentId(), request.slug(), request.name().trim(),
                request.sortOrder(), request.active(), id);
        return find(id);
    }

    private void lockTree() {
        jdbc.execute("select pg_advisory_xact_lock(6048937587124)");
    }

    private void validateParent(UUID id, UUID parentId) {
        if (parentId == null) return;
        var parentExists = jdbc.queryForObject("select exists(select 1 from categories where id = ?)",
                Boolean.class, parentId);
        if (!Boolean.TRUE.equals(parentExists)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Parent category not found");
        }
        if (id != null && Boolean.TRUE.equals(jdbc.queryForObject("""
                with recursive descendants as (
                    select id from categories where id = ?
                    union
                    select c.id from categories c join descendants d on c.parent_id = d.id
                )
                select exists(select 1 from descendants where id = ?)
                """, Boolean.class, id, parentId))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Category hierarchy cannot contain a cycle");
        }
    }

    private CategoryController.Category find(UUID id) {
        return jdbc.query("select id, parent_id, slug, name, sort_order, active from categories where id = ?",
                CATEGORY, id).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Category not found"));
    }
}
