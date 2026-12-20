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
                              String accessKey, String secretKey) {
    @Override
    public String toString() {
        return "ImageStorageProperties[enabled=" + enabled + ", endpoint=" + endpoint
                + ", region=" + region + ", bucket=" + bucket + ", credentials=redacted]";
    }
}

@Configuration
@EnableConfigurationProperties(ImageStorageProperties.class)
class ImageStorageConfiguration {}

@Service
class ImageStorage {
    private final ImageStorageProperties properties;
    private final S3Client client;

    ImageStorage(ImageStorageProperties properties) {
        this.properties = properties;
        if (!properties.enabled()) {
            this.client = null;
            return;
        }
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
        client.putObject(PutObjectRequest.builder().bucket(properties.bucket()).key(key)
                .contentType("image/webp").build(), RequestBody.fromBytes(bytes));
    }

    byte[] read(String key) {
        requireEnabled();
        return client.getObjectAsBytes(GetObjectRequest.builder().bucket(properties.bucket()).key(key).build())
                .asByteArray();
    }

    void delete(String key) {
        requireEnabled();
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

    private void requireEnabled() {
        if (client == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Image storage is not configured");
        }
    }
}
