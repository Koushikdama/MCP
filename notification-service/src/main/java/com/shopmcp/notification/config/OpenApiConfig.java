package com.shopmcp.notification.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.OAuthFlow;
import io.swagger.v3.oas.models.security.OAuthFlows;
import io.swagger.v3.oas.models.security.Scopes;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class OpenApiConfig {

    public static final String OAUTH2 = "oauth2";
    public static final String BEARER_AUTH = "bearerAuth";
    private static final String TITLE = "ShopMCP notification-service";
    private static final String VERSION = "v1";
    private static final String DESCRIPTION = "In-app notification inbox";
    private static final String AUTHORIZATION_URL = "/oauth2/authorize";
    private static final String TOKEN_URL = "/oauth2/token";
    private static final String OAUTH2_DESCRIPTION = "Opens Google's account chooser. "
            + "The first Google sign-in creates your account.";
    private static final String BEARER_DESCRIPTION = "Paste a Firebase ID token.";

    @Bean
    OpenAPI notificationOpenApi() {
        return new OpenAPI()
                .info(new Info().title(TITLE).version(VERSION).description(DESCRIPTION))
                .components(new Components()
                        .addSecuritySchemes(OAUTH2, oauth2Scheme())
                        .addSecuritySchemes(BEARER_AUTH, bearerScheme()))
                .addSecurityItem(new SecurityRequirement().addList(OAUTH2))
                .addSecurityItem(new SecurityRequirement().addList(BEARER_AUTH));
    }

    @Bean
    OpenApiCustomizer oauth2SignInCustomizer() {
        return openApi -> openApi.getPaths().values().stream()
                .flatMap(path -> path.readOperations().stream())
                .filter(OpenApiConfig::needsOauth2Alternative)
                .forEach(operation -> operation.addSecurityItem(new SecurityRequirement().addList(OAUTH2)));
    }

    private static boolean needsOauth2Alternative(Operation operation) {
        return operation.getSecurity() != null
                && operation.getSecurity().stream().anyMatch(requirement -> requirement.containsKey(BEARER_AUTH))
                && operation.getSecurity().stream().noneMatch(requirement -> requirement.containsKey(OAUTH2));
    }

    private static SecurityScheme oauth2Scheme() {
        return new SecurityScheme()
                .type(SecurityScheme.Type.OAUTH2)
                .description(OAUTH2_DESCRIPTION)
                .flows(new OAuthFlows().authorizationCode(new OAuthFlow()
                        .authorizationUrl(AUTHORIZATION_URL)
                        .tokenUrl(TOKEN_URL)
                        .refreshUrl(TOKEN_URL)
                        .scopes(new Scopes())));
    }

    private static SecurityScheme bearerScheme() {
        return new SecurityScheme()
                .type(SecurityScheme.Type.HTTP)
                .scheme("bearer")
                .bearerFormat("JWT")
                .description(BEARER_DESCRIPTION);
    }
}
