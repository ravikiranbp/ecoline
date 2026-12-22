package com.store.corporate;

import java.util.UUID;

import com.store.catalog.CorporateCatalog;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class InquirySubmissionService {
    private final JdbcTemplate jdbc;
    private final CorporateCatalog catalog;
    private final InquiryAbuseControls controls;

    InquirySubmissionService(JdbcTemplate jdbc, CorporateCatalog catalog, InquiryAbuseControls controls) {
        this.jdbc = jdbc;
        this.catalog = catalog;
        this.controls = controls;
    }

    @Transactional
    UUID create(CorporateController.InquiryRequest request) {
        catalog.product(request.productId());
        var phone = com.store.common.PhoneNumbers.normalize(request.phone()).orElseThrow(() ->
                new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST,
                        com.store.common.PhoneNumbers.INVALID_MESSAGE));
        controls.rejectDuplicate(request.productId(), request.name(), phone, request.email(), request.message());
        var id = UUID.randomUUID();
        jdbc.update("""
                insert into corporate_inquiries (id, product_id, customer_name, phone, email, message)
                values (?, ?, ?, ?, ?, ?)
                """, id, request.productId(), request.name().trim(), phone,
                request.email() == null || request.email().isBlank() ? null
                        : request.email().trim().toLowerCase(java.util.Locale.ROOT),
                request.message().trim());
        return id;
    }
}
