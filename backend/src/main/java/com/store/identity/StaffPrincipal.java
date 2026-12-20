package com.store.identity;

import java.util.Collection;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.User;

class StaffPrincipal extends User {
    private final long securityVersion;

    StaffPrincipal(String email, String password, boolean enabled, long securityVersion,
                   Collection<? extends GrantedAuthority> authorities) {
        super(email, password, enabled, true, true, true, authorities);
        this.securityVersion = securityVersion;
    }

    long securityVersion() {
        return securityVersion;
    }
}
