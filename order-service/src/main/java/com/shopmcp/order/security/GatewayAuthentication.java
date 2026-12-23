package com.shopmcp.order.security;

import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

public class GatewayAuthentication extends AbstractAuthenticationToken {

    private static final String NO_CREDENTIALS = "";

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
    public String getCredentials() {
        return NO_CREDENTIALS;
    }

    @Override
    public String getName() {
        return user.userId();
    }

    private static Set<GrantedAuthority> authorities(CurrentUser user) {
        return user.roles().stream()
                .map(role -> new SimpleGrantedAuthority(SystemRole.AUTHORITY_PREFIX + role))
                .collect(Collectors.toUnmodifiableSet());
    }
}
