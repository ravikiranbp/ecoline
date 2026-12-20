package com.store.corporate;

import java.util.List;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@ConfigurationProperties(prefix = "store.corporate")
record CorporateProperties(String whatsappNumber) {
    CorporateProperties {
        if (whatsappNumber != null && !whatsappNumber.isBlank()
                && !whatsappNumber.matches("[1-9][0-9]{6,14}")) {
            throw new IllegalArgumentException("Corporate WhatsApp number must use international digits without +");
        }
    }
}

@Configuration
@EnableConfigurationProperties(CorporateProperties.class)
class CorporateConfiguration {}

@RestController
class CorporateController {
    private final JdbcTemplate jdbc;
    private final CorporateProperties properties;
    private final InquiryChallenges challenges;
    private final InquirySubmissionService submissions;

    CorporateController(JdbcTemplate jdbc, CorporateProperties properties, InquiryChallenges challenges,
                        InquirySubmissionService submissions) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.challenges = challenges;
        this.submissions = submissions;
    }

    @GetMapping("/api/corporate/contact-options")
    ResponseEntity<ContactOptions> options() {
        var number = properties.whatsappNumber();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
                new ContactOptions(number == null || number.isBlank() ? null : "https://wa.me/" + number));
    }

    @PostMapping("/api/corporate/inquiries")
    ResponseEntity<?> create(@Valid @RequestBody InquiryRequest request, HttpServletRequest servlet) {
        if (request.website() != null && !request.website().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Inquiry could not be accepted.");
        }
        if (Boolean.TRUE.equals(servlet.getAttribute(InquiryRateLimitInterceptor.CHALLENGE_REQUIRED))) {
            var challenge = challenges.verifyOrIssue(servlet.getRemoteAddr(), request.challengeId(),
                    request.challengeAnswer());
            if (challenge.isPresent()) {
                var issued = challenge.orElseThrow();
                var problem = org.springframework.http.ProblemDetail.forStatusAndDetail(
                        HttpStatus.PRECONDITION_REQUIRED, "Enter the characters shown to submit your inquiry.");
                problem.setProperty("challengeId", issued.id());
                problem.setProperty("challengeImage", issued.image());
                return ResponseEntity.status(HttpStatus.PRECONDITION_REQUIRED)
                        .cacheControl(CacheControl.noStore()).body(problem);
            }
        }
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(new InquiryId(submissions.create(request)));
    }

    @GetMapping("/api/admin/corporate/inquiries")
    @PreAuthorize("hasAnyRole('ADMIN','MANAGER','ASSOCIATE')")
    ResponseEntity<InquiryPage> list(@RequestParam(required = false) UUID after) {
        var rows = jdbc.query("""
                select id, product_id, customer_name, phone, email, message, created_at
                from corporate_inquiries where (?::uuid is null or id > ?::uuid)
                order by id limit 51
                """, (rs, row) -> new Inquiry(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6),
                rs.getTimestamp(7).toInstant()), after, after);
        boolean more = rows.size() > 50;
        var items = more ? rows.subList(0, 50) : rows;
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new InquiryPage(List.copyOf(items), more ? items.getLast().id() : null));
    }

    record InquiryRequest(@NotNull UUID productId, @NotBlank @Size(max = 200) String name,
                          @NotBlank @Size(max = 30) @Pattern(regexp = "\\+?[0-9][0-9 ()-]{5,29}") String phone,
                          @Email @Size(max = 254) String email, @NotBlank @Size(max = 2000) String message,
                          @Size(max = 200) String website, UUID challengeId,
                          @Size(max = 20) String challengeAnswer) {}
    record InquiryId(UUID id) {}
    record ContactOptions(String whatsappUrl) {}
    record Inquiry(UUID id, UUID productId, String name, String phone, String email,
                   String message, java.time.Instant createdAt) {}
    record InquiryPage(List<Inquiry> items, UUID nextCursor) {}
}
