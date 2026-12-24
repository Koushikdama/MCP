package com.shopmcp.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.shopmcp.user.dto.request.ChangeRoleRequest;
import com.shopmcp.user.dto.request.UpdateUserRoleRequest;
import com.shopmcp.user.dto.response.ManagedUserDetailResponse;
import com.shopmcp.user.entity.Role;
import com.shopmcp.user.entity.RoleAction;
import com.shopmcp.user.entity.RoleAuditAction;
import com.shopmcp.user.entity.RoleAuditEvent;
import com.shopmcp.user.entity.User;
import com.shopmcp.user.entity.UserStatus;
import com.shopmcp.user.exception.CannotModifySelfException;
import com.shopmcp.user.exception.LastAdminException;
import com.shopmcp.user.exception.RoleNotAssignableException;
import com.shopmcp.user.exception.RoleNotFoundException;
import com.shopmcp.user.exception.UserNotFoundException;
import com.shopmcp.user.repository.RoleAuditRepository;
import com.shopmcp.user.repository.RoleRepository;
import com.shopmcp.user.repository.TransactionRunner;
import com.shopmcp.user.repository.Tx;
import com.shopmcp.user.repository.UserRepository;
import com.shopmcp.user.security.CurrentUser;
import com.shopmcp.user.support.Transactions;
import com.shopmcp.user.support.Users;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
class RoleAssignmentServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-14T10:15:30Z");
    private static final CurrentUser ADMIN = new CurrentUser("admin-1", "admin@shopmcp.dev", "Priya",
            Set.of("USER", "ADMIN"), Set.of());
    private static final Role SUPPORT_AGENT = Role.newCustom("role-1", "SUPPORT_AGENT", null,
            List.of("users:read"), "admin-1", NOW);
    private static final Role ADMIN_ROLE = new Role("role-admin", "ADMIN", null, true, List.of(), null, NOW, NOW);

    @Mock
    private UserRepository userRepository;
    @Mock
    private RoleRepository roleRepository;
    @Mock
    private RoleAuditRepository roleAuditRepository;
    @Mock
    private TransactionRunner transactionRunner;
    @Mock
    private ClaimsSynchronizer claimsSynchronizer;
    @Mock
    private UserManagementService userManagementService;

    private Tx tx;
    private RoleAssignmentService service;

    @BeforeEach
    void setUp() {
        tx = Transactions.passThrough(transactionRunner);
        service = new RoleAssignmentService(userRepository, roleRepository, roleAuditRepository, transactionRunner,
                claimsSynchronizer, userManagementService, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void userAndVendorAreNotAssignableThroughAdminApi() {
        StepVerifier.create(service.changeUserRole(ADMIN, "user-1", new UpdateUserRoleRequest("vendor", RoleAction.GRANT)))
                .expectError(RoleNotAssignableException.class)
                .verify();
        StepVerifier.create(service.changeUserRole(ADMIN, "user-1", new UpdateUserRoleRequest("USER", RoleAction.REVOKE)))
                .expectError(RoleNotAssignableException.class)
                .verify();
    }

    @Test
    void adminCannotRevokeOwnAdmin() {
        StepVerifier.create(service.changeUserRole(ADMIN, "admin-1", new UpdateUserRoleRequest("ADMIN", RoleAction.REVOKE)))
                .expectError(CannotModifySelfException.class)
                .verify();
    }

    @Test
    void unknownUserAndUnknownRoleAreNotFound() {
        when(userRepository.findById(tx, "ghost")).thenReturn(Mono.empty());
        StepVerifier.create(service.changeUserRole(ADMIN, "ghost", new UpdateUserRoleRequest("ADMIN", RoleAction.GRANT)))
                .expectError(UserNotFoundException.class)
                .verify();

        when(userRepository.findById(tx, "user-1")).thenReturn(Mono.just(Users.customer("user-1")));
        when(roleRepository.findByName(tx, "NOPE_ROLE")).thenReturn(Mono.empty());
        StepVerifier.create(service.changeUserRole(ADMIN, "user-1",
                        new UpdateUserRoleRequest(" nope_role ", RoleAction.GRANT)))
                .expectError(RoleNotFoundException.class)
                .verify();
    }

    @Test
    void grantWritesUserAuditAndSyncsClaims() {
        User target = Users.customer("user-1");
        when(userRepository.findById(tx, "user-1")).thenReturn(Mono.just(target));
        when(roleRepository.findByName(tx, "SUPPORT_AGENT")).thenReturn(Mono.just(SUPPORT_AGENT));
        when(claimsSynchronizer.sync("user-1")).thenReturn(Mono.empty());
        when(userManagementService.toDetail(any())).thenAnswer(call -> Mono.just(detail(call.getArgument(0))));

        StepVerifier.create(service.changeUserRole(ADMIN, "user-1",
                        new UpdateUserRoleRequest("SUPPORT_AGENT", RoleAction.GRANT)))
                .assertNext(response -> assertThat(response.roles()).containsExactly("USER", "SUPPORT_AGENT"))
                .verifyComplete();

        ArgumentCaptor<RoleAuditEvent> event = ArgumentCaptor.forClass(RoleAuditEvent.class);
        verify(roleAuditRepository).append(eq(tx), event.capture());
        assertThat(event.getValue().action()).isEqualTo(RoleAuditAction.ROLE_GRANTED);
        assertThat(event.getValue().actorId()).isEqualTo("admin-1");
        assertThat(event.getValue().details()).containsEntry("source", "ADMIN_API");
        verify(claimsSynchronizer).sync("user-1");
    }

    @Test
    void grantingHeldRoleIsNoOp() {
        User target = Users.user("user-1", UserStatus.ACTIVE, List.of("USER", "SUPPORT_AGENT"));
        when(userRepository.findById(tx, "user-1")).thenReturn(Mono.just(target));
        when(roleRepository.findByName(tx, "SUPPORT_AGENT")).thenReturn(Mono.just(SUPPORT_AGENT));
        when(userManagementService.toDetail(any())).thenAnswer(call -> Mono.just(detail(call.getArgument(0))));

        StepVerifier.create(service.changeUserRole(ADMIN, "user-1",
                        new UpdateUserRoleRequest("SUPPORT_AGENT", RoleAction.GRANT)))
                .expectNextCount(1)
                .verifyComplete();
        verify(userRepository, never()).save(any(), any());
        verify(roleAuditRepository, never()).append(any(), any());
        verify(claimsSynchronizer, never()).sync(anyString());
    }

    @Test
    void lastActiveAdminKeepsAdmin() {
        when(userRepository.findById(tx, "admin-2")).thenReturn(Mono.just(Users.admin("admin-2")));
        when(roleRepository.findByName(tx, "ADMIN")).thenReturn(Mono.just(ADMIN_ROLE));
        when(userRepository.countActiveAdmins(tx)).thenReturn(Mono.just(1));

        StepVerifier.create(service.changeUserRole(ADMIN, "admin-2", new UpdateUserRoleRequest("ADMIN", RoleAction.REVOKE)))
                .expectError(LastAdminException.class)
                .verify();
        verify(userRepository, never()).save(any(), any());
    }

    @Test
    void internalApiOnlyManagesVendor() {
        StepVerifier.create(service.changeVendorRole(null, "user-1", new ChangeRoleRequest("ADMIN", RoleAction.GRANT)))
                .expectError(RoleNotAssignableException.class)
                .verify();
    }

    @Test
    void internalVendorGrantUsesSystemActorWithoutHeader() {
        when(userRepository.findById(tx, "user-1")).thenReturn(Mono.just(Users.customer("user-1")));
        when(claimsSynchronizer.sync("user-1")).thenReturn(Mono.empty());

        StepVerifier.create(service.changeVendorRole(null, "user-1", new ChangeRoleRequest("VENDOR", RoleAction.GRANT)))
                .assertNext(summary -> assertThat(summary.roles()).containsExactly("USER", "VENDOR"))
                .verifyComplete();
        ArgumentCaptor<RoleAuditEvent> event = ArgumentCaptor.forClass(RoleAuditEvent.class);
        verify(roleAuditRepository).append(eq(tx), event.capture());
        assertThat(event.getValue().actorId()).isEqualTo("SYSTEM");
        assertThat(event.getValue().details()).containsEntry("source", "INTERNAL_API");
    }

    @Test
    void repeatedInternalVendorGrantSyncsClaimsAgain() {
        User vendor = Users.customer("user-1").withRoles(List.of("USER", "VENDOR"));
        when(userRepository.findById(tx, "user-1")).thenReturn(Mono.just(vendor));
        when(claimsSynchronizer.sync("user-1")).thenReturn(Mono.empty());

        StepVerifier.create(service.changeVendorRole(null, "user-1", new ChangeRoleRequest("VENDOR", RoleAction.GRANT)))
                .assertNext(summary -> assertThat(summary.roles()).containsExactly("USER", "VENDOR"))
                .verifyComplete();
        verify(claimsSynchronizer).sync("user-1");
        verifyNoInteractions(roleAuditRepository);
    }

    private static ManagedUserDetailResponse detail(User user) {
        return new ManagedUserDetailResponse(user.id(), user.email(), user.firstName(), user.lastName(), user.phone(),
                user.status(), user.roles(), List.of(), user.lastLoginAt(), user.addressCount(), user.createdAt(),
                user.updatedAt());
    }
}
