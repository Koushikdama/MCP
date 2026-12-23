package com.shopmcp.user;

import com.shopmcp.user.service.BootstrapService;
import com.shopmcp.user.support.EmulatorFirestore;
import com.shopmcp.user.support.GatewayUsers;
import com.shopmcp.user.util.Ids;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.test.StepVerifier;

@SpringBootTest
@AutoConfigureWebTestClient
@EnabledIfEnvironmentVariable(named = EmulatorFirestore.EMULATOR_HOST_VARIABLE, matches = ".+")
class UserServiceContextEmulatorTest {

    private static final String PROJECT_ID = "demo-user-context-" + Ids.newId().substring(0, 8);

    @Autowired
    private WebTestClient webTestClient;
    @Autowired
    private BootstrapService bootstrapService;

    @DynamicPropertySource
    static void firestore(DynamicPropertyRegistry registry) {
        registry.add("shopmcp.firebase.emulator-host", () -> System.getenv(EmulatorFirestore.EMULATOR_HOST_VARIABLE));
        registry.add("shopmcp.firebase.project-id", () -> PROJECT_ID);
        registry.add("shopmcp.bootstrap.admin.email", () -> "");
    }

    @Test
    void seedsSystemRolesAndServesThem() {
        StepVerifier.create(bootstrapService.seedSystemRoles()).verifyComplete();

        webTestClient.mutate().defaultHeaders(GatewayUsers.admin("admin-1")).build()
                .get().uri("/api/roles?type=SYSTEM&sort=name,asc")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.totalElements").isEqualTo(3)
                .jsonPath("$.content[0].name").isEqualTo("ADMIN")
                .jsonPath("$.content[0].implicitPermissions").isEqualTo(true);
    }

    @Test
    void openApiHidesInternalAndAuthPaths() {
        webTestClient.get().uri("/v3/api-docs")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.paths['/api/users/me'].get").exists()
                .jsonPath("$.paths['/internal/auth/accounts']").doesNotExist()
                .jsonPath("$.paths['/internal/auth/sessions']").doesNotExist()
                .jsonPath("$.paths['/internal/auth/federated-sessions']").doesNotExist()
                .jsonPath("$.paths['/internal/auth/users/{userId}/revocations']").doesNotExist()
                .jsonPath("$.paths['/internal/auth/users/{userId}/session-status']").doesNotExist()
                .jsonPath("$.paths['/api/auth/signup']").doesNotExist()
                .jsonPath("$.paths['/api/auth/signin']").doesNotExist()
                .jsonPath("$.paths['/api/auth/refresh']").doesNotExist()
                .jsonPath("$.paths['/api/auth/signout']").doesNotExist();
    }

    @Test
    void protectedEndpointsRequireGatewayUser() {
        webTestClient.get().uri("/api/users/me")
                .exchange()
                .expectStatus().isUnauthorized();
    }
}
