package com.shopmcp.inventory.controller;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.core.ParameterizedTypeReference;

class OpenApiTest extends ControllerTestBase {

    @Test
    void apiDocsArePublicAndListTheInventoryEndpoints() {
        webTestClient.get().uri("/v3/api-docs").exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.paths['/api/inventory']").exists()
                .jsonPath("$.paths['/api/inventory/{productId}']").exists()
                .jsonPath("$.paths['/api/inventory/{productId}/restock']").exists()
                .jsonPath("$.paths['/api/inventory/{productId}/adjust']").exists()
                .jsonPath("$.paths['/api/inventory/{productId}/threshold']").exists()
                .jsonPath("$.paths['/api/inventory/{productId}/movements']").exists()
                .jsonPath("$.components.securitySchemes.bearerAuth.scheme").isEqualTo("bearer");
    }

    @Test
    void apiDocsHideInternalAndRoleSpecificPaths() {
        Map<String, Object> docs = webTestClient.get().uri("/v3/api-docs").exchange()
                .expectStatus().isOk()
                .expectBody(new ParameterizedTypeReference<Map<String, Object>>() {
                })
                .returnResult()
                .getResponseBody();

        assertThat(docs).isNotNull();
        assertThat(docs.get("paths")).isInstanceOfSatisfying(Map.class, paths -> assertThat(paths.keySet())
                .isNotEmpty()
                .noneMatch(path -> path.toString().startsWith("/internal"))
                .noneMatch(path -> path.toString().startsWith("/api/vendor"))
                .noneMatch(path -> path.toString().startsWith("/api/admin")));
    }
}
