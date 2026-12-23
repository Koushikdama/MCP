package com.shopmcp.user.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.user.dto.response.PageResponse;
import com.shopmcp.user.dto.response.PermissionResponse;
import com.shopmcp.user.dto.response.RoleResponse;
import com.shopmcp.user.dto.response.UserResponse;
import com.shopmcp.user.entity.RoleType;
import com.shopmcp.user.entity.UserStatus;
import com.shopmcp.user.exception.LastAdminException;
import com.shopmcp.user.exception.RoleNotFoundException;
import com.shopmcp.user.exception.UserNotFoundException;
import com.shopmcp.user.security.CurrentUser;
import com.shopmcp.user.support.GatewayUsers;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

class UserAndRoleControllersTest extends ControllerTestSupport {

    private static final String STATUS_BODY = """
            {"status":"DISABLED","reason":"chargebacks"}""";
    private static final String ROLE_BODY = """
            {"role":"SUPPORT_AGENT","action":"GRANT"}""";
    private static final Instant NOW = Instant.parse("2026-10-14T11:30:00Z");

    @Test
    void anonymousStatusChangeIsUnauthorized() {
        webTestClient.patch().uri("/api/users/user-1/status")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(STATUS_BODY)
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody().jsonPath(PROBLEM_CODE).isEqualTo("UNAUTHORIZED");
        verify(userManagementService, never()).changeStatus(any(), any(), any());
    }

    @Test
    void ownProfileWinsOverUserIdPath() {
        when(userProfileService.me("user-1")).thenReturn(Mono.just(new UserResponse("user-1", "user-1@example.com",
                "Asha", "Rao", null, UserStatus.ACTIVE, List.of("USER"), List.of(), null, NOW, NOW)));

        as(GatewayUsers.user("user-1"))
                .get().uri("/api/users/me")
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.id").isEqualTo("user-1");
        verify(userManagementService, never()).detail(anyString());
    }

    @Test
    void supportAgentCanListUsers() {
        when(userManagementService.search(any())).thenReturn(Mono.just(PageResponse.of(List.of(), 0, 20, 0)));

        as(GatewayUsers.staff("staff-1", "SUPPORT_AGENT", List.of("users:read", "orders:read")))
                .get().uri("/api/users?search=rao&role=USER&status=ACTIVE&sort=email,asc")
                .headers(gateway("users:read", "orders:read"))
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.totalElements").isEqualTo(0);
    }

    @Test
    void searchParametersAreValidated() {
        as(GatewayUsers.admin("admin-1"))
                .get().uri("/api/users?size=101")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath(PROBLEM_CODE).isEqualTo("VALIDATION_FAILED");
        as(GatewayUsers.admin("admin-1"))
                .get().uri("/api/users?role=support")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath(PROBLEM_CODE).isEqualTo("VALIDATION_FAILED");
        as(GatewayUsers.admin("admin-1"))
                .get().uri("/api/users?status=LOCKED")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath(PROBLEM_CODE).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void statusChangeCarriesGatewayPermissions() {
        when(userManagementService.changeStatus(any(), eq("user-1"), any())).thenReturn(Mono.empty());

        as(GatewayUsers.staff("staff-1", "SUPPORT_AGENT", List.of("users:manage")))
                .patch().uri("/api/users/user-1/status")
                .headers(gateway("users:read", "users:manage"))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(STATUS_BODY)
                .exchange()
                .expectStatus().isOk();

        ArgumentCaptor<CurrentUser> actor = ArgumentCaptor.forClass(CurrentUser.class);
        verify(userManagementService).changeStatus(actor.capture(), eq("user-1"), any());
        assertThat(actor.getValue().userId()).isEqualTo("staff-1");
        assertThat(actor.getValue().permissions()).containsExactlyInAnyOrder("users:read", "users:manage");
    }

    @Test
    void lastAdminIsConflict() {
        when(userManagementService.changeStatus(any(), eq("admin-2"), any()))
                .thenReturn(Mono.error(new LastAdminException()));

        as(GatewayUsers.admin("admin-1"))
                .patch().uri("/api/users/admin-2/status")
                .headers(gateway("users:manage"))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(STATUS_BODY)
                .exchange()
                .expectStatus().isEqualTo(409)
                .expectBody().jsonPath(PROBLEM_CODE).isEqualTo("LAST_ADMIN");
    }

    @Test
    void unknownStatusValueIsMalformed() {
        as(GatewayUsers.admin("admin-1"))
                .patch().uri("/api/users/user-1/status")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("""
                        {"status":"LOCKED"}""")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath(PROBLEM_CODE).isEqualTo("MALFORMED_REQUEST");
    }

    @Test
    void roleAssignmentReachesService() {
        when(roleAssignmentService.changeUserRole(any(), eq("user-1"), any())).thenReturn(Mono.empty());

        as(GatewayUsers.admin("admin-1"))
                .patch().uri("/api/users/user-1/roles")
                .headers(gateway("roles:manage"))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(ROLE_BODY)
                .exchange()
                .expectStatus().isOk();
        verify(roleAssignmentService).changeUserRole(any(), eq("user-1"), any());
    }

    @Test
    void unknownUserIsNotFound() {
        when(userManagementService.detail("ghost")).thenReturn(Mono.error(new UserNotFoundException("ghost")));

        as(GatewayUsers.admin("admin-1"))
                .get().uri("/api/users/ghost")
                .headers(gateway("users:read"))
                .exchange()
                .expectStatus().isNotFound()
                .expectBody().jsonPath(PROBLEM_CODE).isEqualTo("USER_NOT_FOUND");
    }

    @Test
    void catalogIsServed() {
        when(roleService.catalog()).thenReturn(Flux.just(new PermissionResponse("users:read", "users", "read",
                "View users and their details")));

        as(GatewayUsers.admin("admin-1"))
                .get().uri("/api/permissions")
                .headers(gateway("roles:manage"))
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$[0].permission").isEqualTo("users:read");
    }

    @Test
    void createRoleReturnsLocation() {
        when(roleService.create(any(), any())).thenReturn(Mono.just(new RoleResponse("role-1", "ORDER_MANAGER",
                RoleType.CUSTOM, null, List.of("orders:read"), false, 0, "admin-1", NOW, NOW)));

        as(GatewayUsers.admin("admin-1"))
                .post().uri("/api/roles")
                .headers(gateway("roles:manage"))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("""
                        {"name":"ORDER_MANAGER","permissions":["orders:read"]}""")
                .exchange()
                .expectStatus().isCreated()
                .expectHeader().valueEquals(HttpHeaders.LOCATION, "/api/roles/role-1")
                .expectBody()
                .jsonPath("$.type").isEqualTo("CUSTOM")
                .jsonPath("$.description").doesNotExist();
    }

    @Test
    void lowerCaseRoleNameIsValidationFailure() {
        as(GatewayUsers.admin("admin-1"))
                .post().uri("/api/roles")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("""
                        {"name":"order_manager","permissions":["orders:read"]}""")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath(PROBLEM_CODE).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void unknownRoleIsNotFound() {
        when(roleService.get("nope")).thenReturn(Mono.error(new RoleNotFoundException("nope")));

        as(GatewayUsers.admin("admin-1"))
                .get().uri("/api/roles/nope")
                .exchange()
                .expectStatus().isNotFound()
                .expectBody().jsonPath(PROBLEM_CODE).isEqualTo("ROLE_NOT_FOUND");
    }
}
