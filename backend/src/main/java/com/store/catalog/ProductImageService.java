package com.store.catalog;

import java.io.IOException;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@Service
class ProductImageService {
    private final JdbcTemplate jdbc;
    private final ImageStorage storage;
    private final TransactionTemplate transactions;

    ProductImageService(JdbcTemplate jdbc, ImageStorage storage, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.storage = storage;
        this.transactions = new TransactionTemplate(transactionManager);
        this.transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    ProductController.Image upload(UUID productId, MultipartFile file, String altText) throws IOException {
        if (altText.isBlank() || altText.length() > 500) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Alt text is required and limited to 500 characters");
        }
        var bytes = storage.validate(file);
        var key = UUID.randomUUID() + ".webp";
        transactions.executeWithoutResult(status -> {
            if (!Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from products where id = ?)",
                    Boolean.class, productId))) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found");
            }
            jdbc.update("insert into image_upload_reservations (storage_key) values (?)", key);
        });
        return transactions.execute(status -> {
            var reservations = jdbc.query("""
                    select storage_key from image_upload_reservations
                    where storage_key = ? and expires_at > now() for update
                    """, (rs, row) -> rs.getString(1), key);
            if (reservations.isEmpty()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Image upload reservation expired");
            }
            storage.upload(key, bytes);
            var id = UUID.randomUUID();
            jdbc.update("insert into product_images (id, product_id, storage_key, alt_text) values (?, ?, ?, ?)",
                    id, productId, key, altText.trim());
            jdbc.update("delete from image_upload_reservations where storage_key = ?", key);
            return new ProductController.Image(id, altText.trim(), 0, true);
        });
    }

    @Transactional
    void setVisibility(UUID productId, UUID imageId, boolean active) {
        if (jdbc.update("update product_images set active = ? where id = ? and product_id = ?",
                active, imageId, productId) == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Image not found");
        }
    }

    @Transactional
    void delete(UUID productId, UUID imageId) {
        var keys = jdbc.query("delete from product_images where id = ? and product_id = ? returning storage_key",
                (rs, row) -> rs.getString(1), imageId, productId);
        if (keys.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Image not found");
        jdbc.update("insert into image_deletion_jobs (storage_key) values (?)", keys.getFirst());
    }

    @Transactional(readOnly = true)
    byte[] publicImage(UUID productId, UUID imageId) {
        var keys = jdbc.query("""
                with recursive visible as (
                    select id from categories where parent_id is null and active
                    union all
                    select c.id from categories c join visible p on c.parent_id = p.id where c.active
                )
                select i.storage_key from product_images i
                join products p on p.id = i.product_id join visible v on v.id = p.category_id
                where i.id = ? and p.id = ? and i.active and p.active
                """, (rs, row) -> rs.getString(1), imageId, productId);
        if (keys.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Image not found");
        return storage.read(keys.getFirst());
    }

    @Transactional(readOnly = true)
    byte[] adminImage(UUID productId, UUID imageId) {
        var keys = jdbc.query("""
                select storage_key from product_images
                where id = ? and product_id = ?
                """, (rs, row) -> rs.getString(1), imageId, productId);
        if (keys.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Image not found");
        return storage.read(keys.getFirst());
    }
}
