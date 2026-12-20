package com.store.manager_sync;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import com.store.audit.AuditWriter;
import com.store.catalog.ManagerCatalog;
import com.store.identity.StaffIdentity;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class ManagerMappingController {
    record Mapping(UUID productId, String sku, String name, boolean active, UUID managerItemKey) {}
    record Page(List<Mapping> items, UUID nextCursor) {}
    record Update(@NotNull UUID managerItemKey, UUID expectedManagerItemKey,
                  @NotBlank @Size(max = 300) String reason) {}
    record Remove(@NotNull UUID expectedManagerItemKey, @NotBlank @Size(max = 300) String reason) {}
    private record Entry(UUID productId, UUID managerItemKey) {}
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate namedJdbc;
    private final ManagerCatalog catalog;
    private final StaffIdentity identities;
    private final AuditWriter audit;

    ManagerMappingController(JdbcTemplate jdbc, NamedParameterJdbcTemplate namedJdbc, ManagerCatalog catalog,
                             StaffIdentity identities, AuditWriter audit) {
        this.jdbc = jdbc;
        this.namedJdbc = namedJdbc;
        this.catalog = catalog;
        this.identities = identities;
        this.audit = audit;
    }

    @GetMapping("/api/admin/manager-sync/mappings")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    ResponseEntity<Page> list(@RequestParam(required = false) UUID after) {
        var products = catalog.products(after, 51);
        var more = products.size() > 50;
        var page = more ? products.subList(0, 50) : products;
        Map<UUID, UUID> mappings = page.isEmpty() ? Map.of() : namedJdbc.query("""
                select product_id, manager_item_key from manager_item_mappings where product_id in (:ids)
                """, new MapSqlParameterSource("ids", page.stream().map(ManagerCatalog.Product::id).toList()),
                (rs, row) -> new Entry(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class))).stream()
                .collect(Collectors.toMap(Entry::productId, Entry::managerItemKey));
        var items = page.stream().map(product -> new Mapping(product.id(), product.sku(), product.name(),
                product.active(), mappings.get(product.id()))).toList();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new Page(items, more ? page.getLast().id() : null));
    }

    @PutMapping("/api/admin/manager-sync/mappings/{productId}")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    ResponseEntity<Mapping> update(@PathVariable UUID productId, @Valid @RequestBody Update request,
                                   Authentication authentication) {
        var product = catalog.lockProduct(productId);
        var previous = jdbc.query("select manager_item_key from manager_item_mappings where product_id = ?",
                (rs, row) -> rs.getObject(1, UUID.class), productId).stream().findFirst().orElse(null);
        if (!request.managerItemKey().equals(previous)) {
            if (!java.util.Objects.equals(previous, request.expectedManagerItemKey())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Mapping changed; refresh before saving");
            }
            var actor = identities.actor(authentication);
            jdbc.update("""
                    insert into manager_item_mappings (product_id, manager_item_key) values (?, ?)
                    on conflict (product_id) do update set manager_item_key = excluded.manager_item_key,
                        updated_at = now()
                    """, productId, request.managerItemKey());
            audit.managerMappingChanged(actor.id(), productId, product.sku(), previous,
                    request.managerItemKey(), request.reason().trim());
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
                new Mapping(product.id(), product.sku(), product.name(), product.active(), request.managerItemKey()));
    }

    @DeleteMapping("/api/admin/manager-sync/mappings/{productId}")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    ResponseEntity<Void> remove(@PathVariable UUID productId, @Valid @RequestBody Remove request,
                                Authentication authentication) {
        var product = catalog.lockProduct(productId);
        var previous = jdbc.query("select manager_item_key from manager_item_mappings where product_id = ?",
                (rs, row) -> rs.getObject(1, UUID.class), productId).stream().findFirst().orElse(null);
        if (previous != null) {
            if (!previous.equals(request.expectedManagerItemKey())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Mapping changed; refresh before removing");
            }
            var actor = identities.actor(authentication);
            jdbc.update("delete from manager_item_mappings where product_id = ?", productId);
            audit.managerMappingChanged(actor.id(), productId, product.sku(), previous, null, request.reason().trim());
        }
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }
}
