package com.shopmcp.product.security;

import com.shopmcp.product.exception.ProblemDetailWriter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class SecuritySupportConfig {

    @Bean
    CurrentUserResolver currentUserResolver() {
        return new CurrentUserResolver();
    }

    @Bean
    GatewayUserFilter gatewayUserFilter() {
        return new GatewayUserFilter();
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
    ShopSecurity shopSecurity(ProblemDetailAuthenticationEntryPoint entryPoint,
                              ProblemDetailAccessDeniedHandler accessDeniedHandler) {
        return new ShopSecurity(entryPoint, accessDeniedHandler);
    }
}
