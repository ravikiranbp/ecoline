package com.store.identity;

import java.util.Set;
import java.util.UUID;

import com.store.audit.AuditWriter;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class StaffServiceTests {
    @Test
    void createsNormalizedAccountAndAuditsWithoutPassword() {
        var jdbc = mock(JdbcTemplate.class);
        var passwords = mock(PasswordEncoder.class);
        var audit = mock(AuditWriter.class);
        var actorId = UUID.randomUUID();
        var actor = new TestingAuthenticationToken("admin@example.test", null, "ROLE_ADMIN");
        doReturn(java.util.List.of(actorId)).when(jdbc).query(anyString(),
                org.mockito.ArgumentMatchers.<org.springframework.jdbc.core.RowMapper<UUID>>any(),
                eq("admin@example.test"));
        when(passwords.encode("long-enough-password")).thenReturn("password-hash");
        var request = new StaffController.CreateStaffRequest(
                "STAFF@example.test", " Staff ", "long-enough-password", Set.of(StaffController.Role.MANAGER));

        var result = new StaffService(jdbc, passwords, audit).create(request, actor);

        assertEquals("staff@example.test", result.email());
        assertEquals("Staff", result.displayName());
        assertEquals(Set.of(StaffController.Role.MANAGER), result.roles());
        verify(jdbc).update(anyString(), eq(result.id()), eq("staff@example.test"),
                eq("password-hash"), eq("Staff"));
        verify(audit).staffCreated(actorId, result.id(), "staff@example.test", "Staff", "MANAGER");
    }

    @Test
    void rejectsPasswordExceedingBcryptByteLimit() {
        var staff = mock(StaffService.class);
        var request = new StaffController.CreateStaffRequest(
                "staff@example.test", "Staff", "\u00e9".repeat(37), Set.of(StaffController.Role.ASSOCIATE));

        assertThrows(
                org.springframework.web.server.ResponseStatusException.class,
                () -> new StaffController(staff).create(request, mock(org.springframework.security.core.Authentication.class)));
        verifyNoInteractions(staff);
    }

    @Test
    void bootstrapRejectsExistingUsers() {
        var jdbc = mock(JdbcTemplate.class);
        var passwords = mock(PasswordEncoder.class);
        var audit = mock(AuditWriter.class);
        when(jdbc.queryForObject("select exists(select 1 from users)", Boolean.class)).thenReturn(true);
        var request = new StaffController.CreateStaffRequest(
                "admin@example.test", "Admin", "long-enough-password", Set.of(StaffController.Role.ADMIN));

        assertThrows(IllegalStateException.class, () -> new StaffService(jdbc, passwords, audit).bootstrap(request));
        verifyNoInteractions(passwords, audit);
    }
}
