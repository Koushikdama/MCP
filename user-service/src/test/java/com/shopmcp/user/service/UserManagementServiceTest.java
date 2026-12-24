package com.shopmcp.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.user.client.FirebaseIdentityClient;
import com.shopmcp.user.dto.request.InternalUserSearchRequest;
import com.shopmcp.user.dto.request.UpdateUserStatusRequest;
import com.shopmcp.user.dto.request.UserSearchRequest;
import com.shopmcp.user.dto.response.UserCountsResponse;
import com.shopmcp.user.entity.User;
import com.shopmcp.user.entity.UserStatus;
import com.shopmcp.user.exception.AdminTargetForbiddenException;
import com.shopmcp.user.exception.CannotModifySelfException;
import com.shopmcp.user.exception.LastAdminException;
import com.shopmcp.user.exception.UserNotFoundException;
import com.shopmcp.user.exception.ValidationException;
import com.shopmcp.user.repository.TransactionRunner;
import com.shopmcp.user.repository.Tx;
import com.shopmcp.user.repository.UserQuery;
import com.shopmcp.user.repository.UserRepository;
import com.shopmcp.user.security.CurrentUser;
import com.shopmcp.user.support.Transactions;
import com.shopmcp.user.support.Users;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
class UserManagementServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-14T11:02:44Z");
    private static final CurrentUser ADMIN = new CurrentUser("admin-1", "admin@shopmcp.dev", "Priya",
            Set.of("USER", "ADMIN"), Set.of());
    private static final CurrentUser STAFF = new CurrentUser("staff-1", "staff@shopmcp.dev", "Meera",
            Set.of("USER", "SUPPORT_MANAGER"), Set.of("users:read", "users:manage"));
    private static final UpdateUserStatusRequest DISABLE = new UpdateUserStatusRequest(UserStatus.DISABLED, "fraud");

    @Mock
    private UserRepository userRepository;
    @Mock
    private TransactionRunner transactionRunner;
    @Mock
    private PermissionResolver permissionResolver;
    @Mock
    private FirebaseIdentityClient identityClient;

    private Tx tx;
    private UserManagementService service;

    @BeforeEach
    void setUp() {
        tx = Transactions.passThrough(transactionRunner);
        service = new UserManagementService(userRepository, transactionRunner, permissionResolver, identityClient,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void adminCannotDisableSelf() {
        StepVerifier.create(service.changeStatus(ADMIN, "admin-1", DISABLE))
                .expectError(CannotModifySelfException.class)
                .verify();
    }

    @Test
    void unknownTargetIsNotFound() {
        when(userRepository.findById(tx, "ghost")).thenReturn(Mono.empty());

        StepVerifier.create(service.changeStatus(ADMIN, "ghost", DISABLE))
                .expectError(UserNotFoundException.class)
                .verify();
    }

    @Test
    void staffWithUsersManageCannotChangeAnAdmin() {
        when(userRepository.findById(tx, "admin-2")).thenReturn(Mono.just(Users.admin("admin-2")));

        StepVerifier.create(service.changeStatus(STAFF, "admin-2", DISABLE))
                .expectError(AdminTargetForbiddenException.class)
                .verify();
    }

    @Test
    void lastActiveAdminCannotBeDisabled() {
        when(userRepository.findById(tx, "admin-2")).thenReturn(Mono.just(Users.admin("admin-2")));
        when(userRepository.countActiveAdmins(tx)).thenReturn(Mono.just(1));

        StepVerifier.create(service.changeStatus(ADMIN, "admin-2", DISABLE))
                .expectError(LastAdminException.class)
                .verify();
        verify(userRepository, never()).save(any(), any());
    }

    @Test
    void disablingUpdatesFirestoreDisablesIdentityAndRevokesTokens() {
        when(userRepository.findById(tx, "user-1")).thenReturn(Mono.just(Users.customer("user-1")));
        when(identityClient.setDisabled("user-1", true)).thenReturn(Mono.empty());
        when(identityClient.revokeRefreshTokens("user-1")).thenReturn(Mono.empty());
        when(permissionResolver.load()).thenReturn(Mono.just(new RolePermissions(Map.of())));

        StepVerifier.create(service.changeStatus(STAFF, "user-1", DISABLE))
                .assertNext(detail -> assertThat(detail.status()).isEqualTo(UserStatus.DISABLED))
                .verifyComplete();
        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(eq(tx), saved.capture());
        assertThat(saved.getValue().status()).isEqualTo(UserStatus.DISABLED);
        assertThat(saved.getValue().updatedAt()).isEqualTo(NOW);
    }

    @Test
    void sameStatusWritesNothingAndDoesNotRevoke() {
        when(userRepository.findById(tx, "user-1")).thenReturn(Mono.just(Users.customer("user-1")));
        when(identityClient.setDisabled(anyString(), anyBoolean())).thenReturn(Mono.empty());
        when(permissionResolver.load()).thenReturn(Mono.just(new RolePermissions(Map.of())));

        StepVerifier.create(service.changeStatus(ADMIN, "user-1",
                        new UpdateUserStatusRequest(UserStatus.ACTIVE, null)))
                .expectNextCount(1)
                .verifyComplete();
        verify(userRepository, never()).save(any(), any());
        verify(identityClient, never()).revokeRefreshTokens(anyString());
    }

    @Test
    void searchCombinesRoleAndSearchToken() {
        when(userRepository.search(any())).thenReturn(Flux.just(Users.customer("user-1")));
        when(userRepository.count(any())).thenReturn(Mono.just(21L));
        when(permissionResolver.load()).thenReturn(Mono.just(new RolePermissions(Map.of())));

        StepVerifier.create(service.search(new UserSearchRequest(1, 20, "email,asc", "Rao", "USER",
                        UserStatus.ACTIVE)))
                .assertNext(page -> {
                    assertThat(page.totalElements()).isEqualTo(21);
                    assertThat(page.totalPages()).isEqualTo(2);
                    assertThat(page.content()).hasSize(1);
                })
                .verifyComplete();
        ArgumentCaptor<UserQuery> query = ArgumentCaptor.forClass(UserQuery.class);
        verify(userRepository).search(query.capture());
        assertThat(query.getValue()).isEqualTo(new UserQuery(UserStatus.ACTIVE, "USER", "rao", "email", false, 20,
                20));
    }

    @Test
    void searchRejectsUnknownSortField() {
        StepVerifier.create(service.search(new UserSearchRequest(null, null, "password,asc", null, null, null)))
                .expectError(ValidationException.class)
                .verify();
        verify(userRepository, never()).search(any());
    }

    @Test
    void adminPermissionsAreTheFullCatalog() {
        when(userRepository.findById("admin-2")).thenReturn(Mono.just(Users.admin("admin-2")));
        when(permissionResolver.load()).thenReturn(Mono.just(new RolePermissions(Map.of())));

        StepVerifier.create(service.detail("admin-2"))
                .assertNext(detail -> assertThat(detail.permissions()).hasSize(16).isSorted())
                .verifyComplete();
    }

    @Test
    void unknownUserDetailIsNotFound() {
        when(userRepository.findById("ghost")).thenReturn(Mono.empty());

        StepVerifier.create(service.detail("ghost")).expectError(UserNotFoundException.class).verify();
    }

    @Test
    void countsTotalActiveDisabledAndNewUsers() {
        when(userRepository.count(any())).thenReturn(Mono.just(5L), Mono.just(2L), Mono.just(3L));

        StepVerifier.create(service.counts(Users.CREATED, null))
                .expectNext(new UserCountsResponse(7, 5, 2, 3))
                .verifyComplete();
    }

    @Test
    void dateRangeNeedsCreationSort() {
        StepVerifier.create(service.find(new InternalUserSearchRequest(null, null, null, Users.CREATED, null, null,
                        null, "email,asc")))
                .expectError(ValidationException.class)
                .verify();
    }
}
