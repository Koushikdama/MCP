package com.shopmcp.gateway.security;

import com.shopmcp.gateway.exception.ProblemDetailWriter;
import com.shopmcp.gateway.session.SessionCheckingJwtConverter;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ShopSecurityProperties.class)
public class SecuritySupportConfig {

    @Bean
    JwtRoleConverter jwtRoleConverter() {
        return new JwtRoleConverter();
    }

    @Bean
    ProblemDetailAuthenticationEntryPoint problemDetailAuthenticationEntryPoint(ProblemDetailWriter writer) {
        return new ProblemDetailAuthenticationEntryPoint(writer);
    }

    @Bean
    ProblemDetailAccessDeniedHandler problemDetailAccessDeniedHandler(ProblemDetailWriter writer) {
        return new ProblemDetailAccessDeniedHandler(writer);
    }

    @Bean
    ReactiveJwtDecoder firebaseJwtDecoder(ShopSecurityProperties properties) {
        return FirebaseJwtDecoders.create(properties);
    }

    @Bean
    ShopSecurity shopSecurity(ReactiveJwtDecoder jwtDecoder, SessionCheckingJwtConverter jwtConverter,
                              ProblemDetailAuthenticationEntryPoint entryPoint,
                              ProblemDetailAccessDeniedHandler accessDeniedHandler) {
        return new ShopSecurity(jwtDecoder, jwtConverter, entryPoint, accessDeniedHandler);
    }
}
