package com.shopmcp.notification.security;

import com.shopmcp.notification.exception.ProblemDetailWriter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class SecuritySupportConfig {

    @Bean
    CurrentUserResolver currentUserResolver() {
        return new CurrentUserResolver();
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
        return new ShopSecurity(new GatewayUserFilter(), entryPoint, accessDeniedHandler);
    }
}
