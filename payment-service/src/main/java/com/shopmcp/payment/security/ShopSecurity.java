package com.shopmcp.payment.security;

import org.springframework.security.config.web.server.SecurityWebFiltersOrder;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.context.NoOpServerSecurityContextRepository;
import org.springframework.security.web.server.savedrequest.NoOpServerRequestCache;

public class ShopSecurity {

    private final GatewayUserFilter gatewayUserFilter;
    private final ProblemDetailAuthenticationEntryPoint entryPoint;
    private final ProblemDetailAccessDeniedHandler accessDeniedHandler;

    public ShopSecurity(GatewayUserFilter gatewayUserFilter, ProblemDetailAuthenticationEntryPoint entryPoint,
                        ProblemDetailAccessDeniedHandler accessDeniedHandler) {
        this.gatewayUserFilter = gatewayUserFilter;
        this.entryPoint = entryPoint;
        this.accessDeniedHandler = accessDeniedHandler;
    }

    public ServerHttpSecurity statelessGatewayTrust(ServerHttpSecurity http) {
        return http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
                .formLogin(ServerHttpSecurity.FormLoginSpec::disable)
                .logout(ServerHttpSecurity.LogoutSpec::disable)
                .securityContextRepository(NoOpServerSecurityContextRepository.getInstance())
                .requestCache(cache -> cache.requestCache(NoOpServerRequestCache.getInstance()))
                .exceptionHandling(handling -> handling
                        .authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .addFilterAt(gatewayUserFilter, SecurityWebFiltersOrder.AUTHENTICATION);
    }
}
