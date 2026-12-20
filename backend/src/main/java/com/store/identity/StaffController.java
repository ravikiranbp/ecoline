package com.store.identity;

import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/admin/users")
@PreAuthorize("hasRole('ADMIN')")
class StaffController {
    private final StaffService staff;

    StaffController(StaffService staff) {
        this.staff = staff;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    StaffResponse create(@Valid @RequestBody CreateStaffRequest request, Authentication actor) {
        if (request.password().getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Password exceeds 72 UTF-8 bytes");
        }
        return staff.create(request, actor);
    }

    @GetMapping("/me")
    StaffResponse me(Authentication actor) {
        return staff.current(actor);
    }

    @GetMapping
    StaffPage list(@RequestParam(required = false) UUID after,
                   @RequestParam(defaultValue = "50") int limit) {
        if (limit < 1 || limit > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Limit must be between 1 and 100");
        }
        return staff.list(after, limit);
    }

    @PutMapping("/{id}")
    StaffResponse update(@PathVariable UUID id, @Valid @RequestBody UpdateStaffRequest request,
                         Authentication actor) {
        if (request.password() != null
                && request.password().getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Password exceeds 72 UTF-8 bytes");
        }
        return staff.update(id, request, actor);
    }

    enum Role { ADMIN, MANAGER, ASSOCIATE }

    record CreateStaffRequest(
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(max = 200) String displayName,
            @NotBlank @Size(min = 12, max = 72) String password,
            @NotEmpty Set<@jakarta.validation.constraints.NotNull Role> roles) {}

    record UpdateStaffRequest(
            @NotBlank @Size(max = 200) String displayName,
            @jakarta.validation.constraints.NotNull Boolean enabled,
            @NotEmpty Set<@jakarta.validation.constraints.NotNull Role> roles,
            @Size(min = 12, max = 72) String password) {}

    record StaffResponse(UUID id, String email, String displayName, boolean enabled, Set<Role> roles) {}
    record StaffPage(java.util.List<StaffResponse> items, UUID nextCursor) {}
}
