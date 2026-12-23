package com.shopmcp.gateway.session;

import com.shopmcp.gateway.security.JwtRoleConverter;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

@Component
public class SessionCheckingJwtConverter implements Converter<Jwt, Mono<AbstractAuthenticationToken>> {

    private final SessionGuard sessionGuard;
    private final JwtRoleConverter roleConverter;

    public SessionCheckingJwtConverter(SessionGuard sessionGuard, JwtRoleConverter roleConverter) {
        this.sessionGuard = sessionGuard;
        this.roleConverter = roleConverter;
    }

    @Override
    public Mono<AbstractAuthenticationToken> convert(Jwt jwt) {
        return sessionGuard.check(jwt).flatMap(roleConverter::convert);
    }
}
