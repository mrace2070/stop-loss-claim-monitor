package com.stoploss.monitor.security;

import java.util.Collection;
import java.util.List;
import java.util.Set;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import com.stoploss.monitor.user.AppUser;
import com.stoploss.monitor.user.UserRole;

/**
 * UserDetails carrying the resolved broker tenancy (set of group ids the
 * user can read). Analysts have an empty set here because they see all
 * groups; the group check is role-first, set-second (see
 * {@link GroupAccess#assertCanRead(AppUserPrincipal, Long)}).
 */
public record AppUserPrincipal(
        Long id,
        String email,
        String passwordHash,
        UserRole role,
        Set<Long> groupIds) implements UserDetails {

    public static AppUserPrincipal from(AppUser u, Set<Long> groupIds) {
        return new AppUserPrincipal(u.getId(), u.getEmail(), u.getPasswordHash(), u.getRole(), groupIds);
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of(new SimpleGrantedAuthority("ROLE_" + role.name()));
    }

    @Override public String getPassword() { return passwordHash; }
    @Override public String getUsername() { return email; }
    @Override public boolean isAccountNonExpired() { return true; }
    @Override public boolean isAccountNonLocked() { return true; }
    @Override public boolean isCredentialsNonExpired() { return true; }
    @Override public boolean isEnabled() { return true; }
}
