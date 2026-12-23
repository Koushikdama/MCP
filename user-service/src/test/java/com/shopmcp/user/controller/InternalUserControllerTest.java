package com.shopmcp.user.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.user.dto.response.UserSummaryResponse;
import com.shopmcp.user.entity.UserStatus;
import com.shopmcp.user.exception.AddressNotFoundException;
import com.shopmcp.user.exception.RoleNotAssignableException;
import com.shopmcp.user.exception.UserNotFoundException;
import com.shopmcp.user.security.GatewayHeaders;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

class InternalUserControllerTest extends ControllerTestSupport {

    private static final UserSummaryResponse SUMMARY = new UserSummaryResponse("user-1", "asha@example.com", "Asha",
            "Rao", "+919876543210", UserStatus.ACTIVE, List.of("USER", "VENDOR"));

    @Test
    void summaryAndNotFound() {
        when(internalUserService.summary("user-1")).thenReturn(Mono.just(SUMMARY));
        when(internalUserService.summary("ghost")).thenReturn(Mono.error(new UserNotFoundException("ghost")));

        webTestClient.get().uri("/internal/users/user-1")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.roles[1]").isEqualTo("VENDOR")
                .jsonPath("$.permissions").doesNotExist();
        webTestClient.get().uri("/internal/users/ghost")
                .exchange()
                .expectStatus().isNotFound()
                .expectBody().jsonPath(PROBLEM_CODE).isEqualTo("USER_NOT_FOUND");
    }

    @Test
    void adminsPathWinsOverUserId() {
        when(internalUserService.activeAdmins()).thenReturn(Flux.just(SUMMARY));

        webTestClient.get().uri("/internal/users/admins")
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$[0].id").isEqualTo("user-1");
    }

    @Test
    void foreignAddressIsNotFound() {
        when(internalUserService.address("user-a", "addr-of-b"))
                .thenReturn(Mono.error(new AddressNotFoundException("addr-of-b")));

        webTestClient.get().uri("/internal/users/user-a/addresses/addr-of-b")
                .exchange()
                .expectStatus().isNotFound()
                .expectBody().jsonPath(PROBLEM_CODE).isEqualTo("ADDRESS_NOT_FOUND");
    }

    @Test
    void vendorGrantPassesActorHeader() {
        when(roleAssignmentService.changeVendorRole(eq("admin-1"), eq("user-1"), any())).thenReturn(Mono.just(SUMMARY));

        webTestClient.post().uri("/internal/users/user-1/roles")
                .header(GatewayHeaders.USER_ID, "admin-1")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("""
                        {"role":"VENDOR","action":"GRANT"}""")
                .exchange()
                .expectStatus().isOk();
        verify(roleAssignmentService).changeVendorRole(eq("admin-1"), eq("user-1"), any());
    }

    @Test
    void nonVendorRoleIsNotAssignable() {
        when(roleAssignmentService.changeVendorRole(any(), eq("user-1"), any()))
                .thenReturn(Mono.error(new RoleNotAssignableException("ADMIN")));

        webTestClient.post().uri("/internal/users/user-1/roles")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("""
                        {"role":"ADMIN","action":"GRANT"}""")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath(PROBLEM_CODE).isEqualTo("ROLE_NOT_ASSIGNABLE");
    }
}
