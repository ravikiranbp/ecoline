package com.store.catalog;

import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.core.exception.SdkException;

@Configuration
@EnableScheduling
class ImageDeletionScheduling {}

@Component
class ImageDeletionWorker {
    private static final Logger log = LoggerFactory.getLogger(ImageDeletionWorker.class);
    private record Job(String key, UUID token) {}
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final ImageStorage storage;
    private final ImageStorageProperties properties;

    ImageDeletionWorker(JdbcTemplate jdbc, TransactionTemplate transactions,
                        ImageStorage storage, ImageStorageProperties properties) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.storage = storage;
        this.properties = properties;
    }

    @Scheduled(fixedDelay = 60000, initialDelay = 60000)
    void process() {
        if (!properties.enabled()) return;
        transactions.executeWithoutResult(status -> queueExpiredUploads());
        for (int i = 0; i < 20; i++) {
            var job = transactions.execute(status -> claim());
            if (job == null) return;
            try {
                storage.delete(job.key());
                jdbc.update("delete from image_deletion_jobs where storage_key = ? and lease_token = ?",
                        job.key(), job.token());
            } catch (SdkException exception) {
                jdbc.update("""
                        update image_deletion_jobs
                        set attempts = attempts + 1,
                            status = case when attempts + 1 >= 10 then 'DEAD' else 'PENDING' end,
                            next_retry_at = now() + make_interval(secs => least(3600, 60 * (attempts + 1))),
                            lease_token = null, lease_until = null, last_error = ?
                        where storage_key = ? and lease_token = ?
                        """, exception.getClass().getSimpleName(), job.key(), job.token());
                log.error("event=image_deletion_failed storage_key={}", job.key(), exception);
            }
        }
    }

    private void queueExpiredUploads() {
        var keys = jdbc.query("""
                delete from image_upload_reservations where storage_key in (
                    select storage_key from image_upload_reservations where expires_at <= now()
                    order by expires_at for update skip locked limit 20
                ) returning storage_key
                """, (rs, row) -> rs.getString(1));
        for (var key : keys) {
            jdbc.update("insert into image_deletion_jobs (storage_key) values (?)", key);
        }
    }

    private Job claim() {
        var keys = jdbc.query("""
                select storage_key from image_deletion_jobs
                where (status = 'PENDING' and next_retry_at <= now())
                   or (status = 'PROCESSING' and lease_until <= now())
                order by next_retry_at, created_at
                for update skip locked limit 1
                """, (rs, row) -> rs.getString(1));
        if (keys.isEmpty()) return null;
        var token = UUID.randomUUID();
        jdbc.update("""
                update image_deletion_jobs set status = 'PROCESSING', lease_token = ?,
                    lease_until = now() + interval '5 minutes'
                where storage_key = ?
                """, token, keys.getFirst());
        return new Job(keys.getFirst(), token);
    }
}
