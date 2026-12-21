package com.store.catalog;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;

import javax.imageio.ImageIO;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.multipart.MultipartFile;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetBucketVersioningRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

@ConfigurationProperties(prefix = "store.images")
record ImageStorageProperties(boolean enabled, URI endpoint, String region, String bucket,
                              String accessKey, String secretKey, String localDirectory) {
    @Override
    public String toString() {
        return "ImageStorageProperties[enabled=" + enabled + ", endpoint=" + endpoint
                + ", region=" + region + ", bucket=" + bucket + ", localDirectory=" + localDirectory
                + ", credentials=redacted]";
    }
}

@Configuration
@EnableConfigurationProperties(ImageStorageProperties.class)
class ImageStorageConfiguration {}

@Service
class ImageStorage {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ImageStorage.class);
    private static final java.util.regex.Pattern KEY =
            java.util.regex.Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.webp");
    private final ImageStorageProperties properties;
    private final S3Client client;
    /** Development-only filesystem store, used when S3 is disabled and IMAGE_STORAGE_LOCAL_DIR is set. */
    private final java.nio.file.Path local;

    ImageStorage(ImageStorageProperties properties) {
        this.properties = properties;
        if (!properties.enabled()) {
            this.client = null;
            var dir = properties.localDirectory();
            if (dir == null || dir.isBlank()) {
                this.local = null;
                return;
            }
            try {
                this.local = java.nio.file.Files.createDirectories(java.nio.file.Path.of(dir.trim())).toRealPath();
            } catch (IOException exception) {
                throw new IllegalStateException("Cannot use local image directory " + dir, exception);
            }
            log.warn("event=image_storage_local directory={} note=development_only", local);
            return;
        }
        if (properties.localDirectory() != null && !properties.localDirectory().isBlank()) {
            throw new IllegalStateException("Configure either S3 image storage or a local image directory, not both");
        }
        this.local = null;
        if (properties.endpoint() == null || !"https".equalsIgnoreCase(properties.endpoint().getScheme())
                || properties.endpoint().getHost() == null || properties.endpoint().getUserInfo() != null
                || properties.region().isBlank() || properties.bucket().isBlank()
                || properties.accessKey().isBlank() || properties.secretKey().isBlank()) {
            throw new IllegalStateException("Enabled image storage requires an HTTPS endpoint, region, bucket and credentials");
        }
        this.client = S3Client.builder().endpointOverride(properties.endpoint())
                .region(Region.of(properties.region()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(properties.accessKey(), properties.secretKey())))
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
                .overrideConfiguration(config -> config.apiCallTimeout(Duration.ofSeconds(60)))
                .build();
    }

    byte[] validate(MultipartFile file) throws IOException {
        requireEnabled();
        if (file.isEmpty() || file.getSize() > 5_000_000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Image must be between 1 byte and 5 MB");
        }
        var bytes = file.getBytes();
        try (var stream = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Image must be valid WebP");
            var reader = readers.next();
            try {
                if (!"webp".equalsIgnoreCase(reader.getFormatName())) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Image must be valid WebP");
                }
                reader.setInput(stream);
                var width = reader.getWidth(0);
                var height = reader.getHeight(0);
                if (width > 4096 || height > 4096 || (long) width * height > 16_000_000) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Image dimensions exceed the limit");
                }
                reader.read(0);
            } finally {
                reader.dispose();
            }
        } catch (IOException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Image must be valid WebP", exception);
        }
        return bytes;
    }

    void upload(String key, byte[] bytes) {
        requireEnabled();
        if (local != null) {
            try {
                var target = localPath(key);
                var temp = java.nio.file.Files.createTempFile(local, "upload-", ".tmp");
                java.nio.file.Files.write(temp, bytes);
                java.nio.file.Files.move(temp, target, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException exception) {
                throw new java.io.UncheckedIOException(exception);
            }
            return;
        }
        client.putObject(PutObjectRequest.builder().bucket(properties.bucket()).key(key)
                .contentType("image/webp").build(), RequestBody.fromBytes(bytes));
    }

    byte[] read(String key) {
        requireEnabled();
        if (local != null) {
            try {
                return java.nio.file.Files.readAllBytes(localPath(key));
            } catch (java.nio.file.NoSuchFileException exception) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Image not found");
            } catch (IOException exception) {
                throw new java.io.UncheckedIOException(exception);
            }
        }
        return client.getObjectAsBytes(GetObjectRequest.builder().bucket(properties.bucket()).key(key).build())
                .asByteArray();
    }

    void delete(String key) {
        requireEnabled();
        if (local != null) {
            try {
                java.nio.file.Files.deleteIfExists(localPath(key));
            } catch (IOException exception) {
                throw new java.io.UncheckedIOException(exception);
            }
            return;
        }
        var versioning = client.getBucketVersioning(GetBucketVersioningRequest.builder()
                .bucket(properties.bucket()).build()).statusAsString();
        if (versioning != null && !versioning.isBlank()) {
            throw software.amazon.awssdk.core.exception.SdkClientException.create(
                    "Permanent image deletion requires an unversioned bucket");
        }
        client.deleteObject(DeleteObjectRequest.builder().bucket(properties.bucket()).key(key).build());
    }

    @jakarta.annotation.PreDestroy
    void close() {
        if (client != null) client.close();
    }

    boolean available() {
        return client != null || local != null;
    }

    /** Resolves a generated key inside the local directory; rejects anything else (no path traversal). */
    private java.nio.file.Path localPath(String key) {
        if (key == null || !KEY.matcher(key).matches()) {
            throw new IllegalArgumentException("Invalid image storage key");
        }
        return local.resolve(key);
    }

    private void requireEnabled() {
        if (client == null && local == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Image storage is not configured");
        }
    }
}
