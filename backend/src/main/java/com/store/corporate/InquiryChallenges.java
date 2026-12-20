package com.store.corporate;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import javax.imageio.ImageIO;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
class InquiryChallenges {
    record Challenge(UUID id, String image) {}
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private final SecureRandom random = new SecureRandom();
    private final JdbcTemplate jdbc;

    InquiryChallenges(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    Optional<Challenge> verifyOrIssue(String address, UUID challengeId, String answer) {
        if (challengeId != null) {
            var hashes = jdbc.query("""
                    delete from corporate_inquiry_challenges
                    where id = ? and client_address = ?::inet and expires_at > clock_timestamp()
                    returning answer_hash
                    """, (rs, row) -> rs.getBytes(1), challengeId, address);
            if (!hashes.isEmpty() && answer != null && answer.matches("[A-Za-z2-9]{5}")
                    && MessageDigest.isEqual(hashes.getFirst(), hash(challengeId, answer))) return Optional.empty();
        }
        var id = UUID.randomUUID();
        var text = new StringBuilder();
        for (int i = 0; i < 5; i++) text.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        var image = render(text.toString());
        jdbc.update("""
                insert into corporate_inquiry_challenges (id, client_address, answer_hash, expires_at)
                values (?, ?::inet, ?, clock_timestamp() + interval '3 minutes')
                """, id, address, hash(id, text.toString()));
        return Optional.of(new Challenge(id, image));
    }

    private byte[] hash(UUID id, String answer) {
        try {
            return MessageDigest.getInstance("SHA-256")
                    .digest((id + ":" + answer.toUpperCase(Locale.ROOT)).getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private String render(String text) {
        var image = new BufferedImage(200, 70, BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, image.getWidth(), image.getHeight());
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 34));
            for (int i = 0; i < text.length(); i++) {
                var previous = graphics.getTransform();
                graphics.rotate((random.nextInt(21) - 10) * Math.PI / 180, 25 + i * 36, 44);
                graphics.setColor(new Color(random.nextInt(80), random.nextInt(80), random.nextInt(80)));
                graphics.drawString(text.substring(i, i + 1), 13 + i * 36, 47 + random.nextInt(7));
                graphics.setTransform(previous);
            }
            graphics.setStroke(new BasicStroke(1.2f));
            for (int i = 0; i < 4; i++) {
                graphics.setColor(new Color(120 + random.nextInt(80), 120 + random.nextInt(80),
                        120 + random.nextInt(80)));
                graphics.drawLine(random.nextInt(200), random.nextInt(70), random.nextInt(200), random.nextInt(70));
            }
        } finally {
            graphics.dispose();
        }
        try (var output = new ByteArrayOutputStream()) {
            if (!ImageIO.write(image, "png", output)) throw new IllegalStateException("PNG encoder is unavailable");
            return Base64.getEncoder().encodeToString(output.toByteArray());
        } catch (IOException exception) {
            throw new IllegalStateException("Could not create inquiry challenge", exception);
        }
    }

    @Scheduled(fixedDelay = 60000, initialDelay = 60000)
    void cleanup() {
        jdbc.update("delete from corporate_inquiry_challenges where expires_at <= now()");
    }
}
