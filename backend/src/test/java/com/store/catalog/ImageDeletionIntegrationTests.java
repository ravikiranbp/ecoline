package com.store.catalog;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.core.exception.SdkClientException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named = "EUROLINE_PG_TEST", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "server.servlet.session.cookie.secure=false")
class ImageDeletionIntegrationTests {
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate transactions;
    @Autowired PlatformTransactionManager transactionManager;

    @Test
    void deletesAndRetriesFailedJobsUntilDeadLetter() {
        var storage = mock(ImageStorage.class);
        org.mockito.Mockito.when(storage.available()).thenReturn(true);
        var worker = new ImageDeletionWorker(jdbc, transactions, storage,
                new ImageStorageProperties(true, null, "", "", "", "", null));
        var successful = UUID.randomUUID() + ".webp";
        jdbc.update("insert into image_deletion_jobs (storage_key) values (?)", successful);
        worker.process();
        verify(storage).delete(successful);
        assertEquals(0, jdbc.queryForObject(
                "select count(*) from image_deletion_jobs where storage_key = ?", Integer.class, successful));

        var failed = UUID.randomUUID() + ".webp";
        jdbc.update("insert into image_deletion_jobs (storage_key) values (?)", failed);
        doThrow(SdkClientException.create("test failure")).when(storage).delete(failed);
        for (int attempt = 1; attempt <= 10; attempt++) {
            worker.process();
            assertEquals(attempt, jdbc.queryForObject(
                    "select attempts from image_deletion_jobs where storage_key = ?", Integer.class, failed));
            if (attempt < 10) {
                assertEquals("PENDING", jdbc.queryForObject(
                        "select status from image_deletion_jobs where storage_key = ?", String.class, failed));
                jdbc.update("update image_deletion_jobs set next_retry_at = now() where storage_key = ?", failed);
            }
        }
        assertEquals("DEAD", jdbc.queryForObject(
                "select status from image_deletion_jobs where storage_key = ?", String.class, failed));
        assertNull(jdbc.queryForObject(
                "select lease_token from image_deletion_jobs where storage_key = ?", UUID.class, failed));
    }

    @Test
    void failedUploadIsDurablyQueuedButSuccessfulUploadIsKept() throws Exception {
        var storage = mock(ImageStorage.class);
        org.mockito.Mockito.when(storage.available()).thenReturn(true);
        var worker = new ImageDeletionWorker(jdbc, transactions, storage,
                new ImageStorageProperties(true, null, "", "", "", "", null));
        var service = new ProductImageService(jdbc, storage, transactionManager);
        var category = UUID.randomUUID();
        var product = UUID.randomUUID();
        jdbc.update("insert into categories (id, slug, name) values (?, ?, ?)",
                category, "test-" + category, "Test");
        jdbc.update("insert into products (id, category_id, sku, name, storefront_channel) values (?, ?, ?, ?, ?)",
                product, category, product.toString(), "Test", "BOTH");
        try {
            var file = new MockMultipartFile("file", "test.webp", "image/webp", new byte[] {1});
            when(storage.validate(file)).thenReturn(new byte[] {1});
            doThrow(SdkClientException.create("upload failed")).when(storage).upload(anyString(), any(byte[].class));
            assertThrows(SdkClientException.class, () -> service.upload(product, file, "Front"));
            var orphan = jdbc.queryForObject("select storage_key from image_upload_reservations", String.class);
            jdbc.update("update image_upload_reservations set expires_at = now() where storage_key = ?", orphan);
            worker.process();
            verify(storage).delete(orphan);
            assertEquals(0, jdbc.queryForObject(
                    "select count(*) from image_upload_reservations where storage_key = ?", Integer.class, orphan));

            reset(storage);
            when(storage.validate(file)).thenReturn(new byte[] {1});
            var image = service.upload(product, file, "Front");
            var savedKey = jdbc.queryForObject("select storage_key from product_images where id = ?",
                    String.class, image.id());
            worker.process();
            verify(storage, never()).delete(savedKey);
            assertEquals(0, jdbc.queryForObject(
                    "select count(*) from image_upload_reservations where storage_key = ?", Integer.class, savedKey));
        } finally {
            jdbc.update("delete from product_images where product_id = ?", product);
            jdbc.update("delete from products where id = ?", product);
            jdbc.update("delete from categories where id = ?", category);
        }
    }

    @Test
    void cleanupSkipsAnUploadWhoseReservationIsLocked() throws Exception {
        var storage = mock(ImageStorage.class);
        org.mockito.Mockito.when(storage.available()).thenReturn(true);
        var worker = new ImageDeletionWorker(jdbc, transactions, storage,
                new ImageStorageProperties(true, null, "", "", "", "", null));
        var key = UUID.randomUUID() + ".webp";
        jdbc.update("insert into image_upload_reservations (storage_key, expires_at) values (?, now())", key);
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var holding = CompletableFuture.runAsync(() -> transactions.executeWithoutResult(status -> {
            jdbc.queryForObject("select storage_key from image_upload_reservations where storage_key = ? for update",
                    String.class, key);
            locked.countDown();
            try {
                if (!release.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Lock test timed out");
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(exception);
            }
        }));
        try {
            assertTrue(locked.await(5, TimeUnit.SECONDS));
            worker.process();
            verify(storage, never()).delete(key);
        } finally {
            release.countDown();
            holding.get(10, TimeUnit.SECONDS);
        }
        worker.process();
        verify(storage).delete(key);
    }
}
