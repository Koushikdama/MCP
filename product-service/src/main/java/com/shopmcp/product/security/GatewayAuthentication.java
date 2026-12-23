package com.shopmcp.product.security;

import java.util.Collection;
import java.util.stream.Collectors;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

public final class GatewayAuthentication extends AbstractAuthenticationToken {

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
    public Object getCredentials() {
        return NO_CREDENTIALS;
    }

    @Override
    public String getName() {
        return user.userId();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof GatewayAuthentication that && super.equals(that) && user.equals(that.user);
    }

    @Override
    public int hashCode() {
        return 31 * super.hashCode() + user.hashCode();
    }

    static Collection<GrantedAuthority> authorities(CurrentUser user) {
        return user.roles().stream()
                .<GrantedAuthority>map(role -> new SimpleGrantedAuthority(SystemRole.AUTHORITY_PREFIX + role))
                .collect(Collectors.toUnmodifiableSet());
    }
}
