package com.prism.aml.security;

import com.prism.aml.module.auth.UserProfile;
import org.springframework.security.core.CredentialsContainer;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.List;

public final class RbacPrincipal implements UserDetails, CredentialsContainer {

    private final UserProfile profile;
    private final boolean enabled;
    private final boolean locked;
    private final long tokenVersion;
    private final List<SimpleGrantedAuthority> authorities;
    private String passwordHash;

    RbacPrincipal(UserProfile profile, boolean enabled, boolean locked, long tokenVersion, String passwordHash) {
        this.profile = profile;
        this.enabled = enabled;
        this.locked = locked;
        this.tokenVersion = tokenVersion;
        this.passwordHash = passwordHash;
        this.authorities = profile.roles().stream()
                .map(role -> new SimpleGrantedAuthority("ROLE_" + role))
                .toList();
    }

    public UserProfile profile() {
        return profile;
    }

    long tokenVersion() {
        return tokenVersion;
    }

    @Override
    public List<? extends GrantedAuthority> getAuthorities() {
        return authorities;
    }

    @Override
    public String getPassword() {
        return passwordHash;
    }

    @Override
    public String getUsername() {
        return profile.username();
    }

    @Override
    public boolean isAccountNonExpired() {
        return true;
    }

    @Override
    public boolean isAccountNonLocked() {
        return !locked;
    }

    @Override
    public boolean isCredentialsNonExpired() {
        return true;
    }

    @Override
    public boolean isEnabled() {
        return enabled;
    }

    @Override
    public void eraseCredentials() {
        passwordHash = null;
    }
}
