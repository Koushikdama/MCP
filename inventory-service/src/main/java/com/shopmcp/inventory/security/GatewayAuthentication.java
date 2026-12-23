package com.shopmcp.inventory.security;

import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

public class GatewayAuthentication extends AbstractAuthenticationToken {

    private final CurrentUser user;

    public GatewayAuthentication(CurrentUser user) {
        super(authorities(user));
        this.user = user;
        setAuthenticated(true);
    }

    @Override
    public CurrentUser getPrincipal() {
        return user;
    }

    @Override
    public Object getCredentials() {
        return "";
    }

    @Override
    public String getName() {
        return user.userId();
    }

    public static Set<GrantedAuthority> authorities(CurrentUser user) {
        return user.roles().stream()
                .map(role -> new SimpleGrantedAuthority(SystemRole.AUTHORITY_PREFIX + role))
                .collect(Collectors.toUnmodifiableSet());
    }
}
