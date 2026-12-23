package com.shopmcp.gateway.config;

import com.shopmcp.gateway.exception.GlobalExceptionHandler;
import com.shopmcp.gateway.exception.ProblemDetailWriter;
import com.shopmcp.gateway.web.CorrelationContextPropagation;
import com.shopmcp.gateway.web.CorrelationIdFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.codec.ServerCodecConfigurer;

@Configuration(proxyBeanMethods = false)
public class WebSupportConfig {

    @Bean
    ProblemDetailWriter problemDetailWriter(ServerCodecConfigurer serverCodecConfigurer) {
        return new ProblemDetailWriter(serverCodecConfigurer);
    }

    @Bean
    GlobalExceptionHandler globalExceptionHandler(ProblemDetailWriter problemDetailWriter) {
        return new GlobalExceptionHandler(problemDetailWriter);
    }

    @Bean
    CorrelationIdFilter correlationIdFilter() {
        return new CorrelationIdFilter();
    }

    @Bean
    CorrelationContextPropagation correlationContextPropagation() {
        return new CorrelationContextPropagation();
    }
}
