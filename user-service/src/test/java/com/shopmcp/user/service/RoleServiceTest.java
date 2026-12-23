package com.shopmcp.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.user.config.UserRulesProperties;
import com.shopmcp.user.dto.request.CreateRoleRequest;
import com.shopmcp.user.dto.request.UpdateRoleRequest;
import com.shopmcp.user.entity.Role;
import com.shopmcp.user.entity.RoleAuditAction;
import com.shopmcp.user.entity.RoleAuditEvent;
import com.shopmcp.user.exception.CustomRoleLimitReachedException;
import com.shopmcp.user.exception.FieldViolation;
import com.shopmcp.user.exception.InvalidPermissionException;
import com.shopmcp.user.exception.ProblemProperties;
import com.shopmcp.user.exception.ReservedRoleNameException;
import com.shopmcp.user.exception.RoleAlreadyExistsException;
import com.shopmcp.user.exception.RoleInUseException;
import com.shopmcp.user.exception.SystemRoleImmutableException;
import com.shopmcp.user.repository.RoleAuditRepository;
import com.shopmcp.user.repository.RoleRepository;
import com.shopmcp.user.repository.TransactionRunner;
import com.shopmcp.user.repository.Tx;
import com.shopmcp.user.repository.UserRepository;
import com.shopmcp.user.security.CurrentUser;
import com.shopmcp.user.support.Transactions;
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
class RoleServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-14T11:30:00Z");
    private static final CurrentUser ADMIN = new CurrentUser("admin-1", "admin@shopmcp.dev", "Priya",
            Set.of("USER", "ADMIN"), Set.of());
    private static final Role SUPPORT_AGENT = Role.newCustom("role-1", "SUPPORT_AGENT", "Support",
            List.of("orders:read", "users:read"), "admin-1", NOW);
    private static final Role VENDOR = new Role("role-vendor", "VENDOR", null, true, List.of(), null, NOW, NOW);

    @Mock
    private RoleRepository roleRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private RoleAuditRepository roleAuditRepository;
    @Mock
    private TransactionRunner transactionRunner;
    @Mock
    private ClaimsSynchronizer claimsSynchronizer;
    @Mock
    private UserManagementService userManagementService;

    private Tx tx;
    private RoleService service;

    @BeforeEach
    void setUp() {
        tx = Transactions.passThrough(transactionRunner);
        service = new RoleService(roleRepository, userRepository, roleAuditRepository, transactionRunner,
                new PermissionSetValidator(), claimsSynchronizer, userManagementService, new UserRulesProperties(5, 2),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void reservedNamesAreRefused() {
        StepVerifier.create(service.create(ADMIN, new CreateRoleRequest("ANONYMOUS", null, List.of("users:read"))))
                .expectError(ReservedRoleNameException.class)
                .verify();
    }

    @Test
    void invalidPermissionsListEveryBadEntry() {
        StepVerifier.create(service.create(ADMIN, new CreateRoleRequest("ORDER_MANAGER", null,
                        List.of("orders:read", "orders:delete", "orders:read"))))
                .expectErrorSatisfies(error -> {
                    assertThat(error).isInstanceOf(InvalidPermissionException.class);
                    List<Object> errors = List.copyOf((List<?>) ((InvalidPermissionException) error).getProperties()
                            .get(ProblemProperties.ERRORS));
                    assertThat(errors).containsExactly(
                            new FieldViolation("permissions[1]", "not in the permission catalog", "orders:delete"),
                            new FieldViolation("permissions[2]", "duplicate permission", "orders:read"));
                })
                .verify();
        StepVerifier.create(service.create(ADMIN, new CreateRoleRequest("ORDER_MANAGER", null, List.of())))
                .expectError(InvalidPermissionException.class)
                .verify();
    }

    @Test
    void customRoleLimitIsEnforced() {
        when(roleRepository.customRoleCount(tx)).thenReturn(Mono.just(2L));

        StepVerifier.create(service.create(ADMIN, new CreateRoleRequest("ORDER_MANAGER", null, List.of("orders:read"))))
                .expectError(CustomRoleLimitReachedException.class)
                .verify();
    }

    @Test
    void duplicateNameIsConflict() {
        when(roleRepository.customRoleCount(tx)).thenReturn(Mono.just(1L));
        when(roleRepository.existsByName(tx, "SUPPORT_AGENT")).thenReturn(Mono.just(true));

        StepVerifier.create(service.create(ADMIN, new CreateRoleRequest("SUPPORT_AGENT", null, List.of("users:read"))))
                .expectError(RoleAlreadyExistsException.class)
                .verify();
        verify(roleRepository, never()).create(any(), any());
    }

    @Test
    void createWritesRoleCounterAndAudit() {
        when(roleRepository.customRoleCount(tx)).thenReturn(Mono.just(1L));
        when(roleRepository.existsByName(tx, "ORDER_MANAGER")).thenReturn(Mono.just(false));

        StepVerifier.create(service.create(ADMIN, new CreateRoleRequest(" ORDER_MANAGER ", "  Ops  ",
                        List.of("orders:read", "orders:manage", "payments:read"))))
                .assertNext(response -> {
                    assertThat(response.name()).isEqualTo("ORDER_MANAGER");
                    assertThat(response.description()).isEqualTo("Ops");
                    assertThat(response.permissions()).containsExactly("orders:manage", "orders:read", "payments:read");
                    assertThat(response.userCount()).isZero();
                    assertThat(response.createdBy()).isEqualTo("admin-1");
                    assertThat(response.implicitPermissions()).isFalse();
                })
                .verifyComplete();
        verify(roleRepository).setCustomRoleCount(tx, 2L);
        ArgumentCaptor<RoleAuditEvent> event = ArgumentCaptor.forClass(RoleAuditEvent.class);
        verify(roleAuditRepository).append(eq(tx), event.capture());
        assertThat(event.getValue().action()).isEqualTo(RoleAuditAction.ROLE_CREATED);
    }

    @Test
    void systemRolesAreImmutable() {
        when(roleRepository.findById(tx, "role-vendor")).thenReturn(Mono.just(VENDOR));

        StepVerifier.create(service.update(ADMIN, "role-vendor", new UpdateRoleRequest(null, List.of("users:read"))))
                .expectError(SystemRoleImmutableException.class)
                .verify();
        StepVerifier.create(service.delete(ADMIN, "role-vendor"))
                .expectError(SystemRoleImmutableException.class)
                .verify();
    }

    @Test
    void assignedRoleCannotBeDeleted() {
        when(roleRepository.findById(tx, "role-1")).thenReturn(Mono.just(SUPPORT_AGENT));
        when(userRepository.countByRole(tx, "SUPPORT_AGENT")).thenReturn(Mono.just(3L));
        when(roleRepository.customRoleCount(tx)).thenReturn(Mono.just(1L));

        StepVerifier.create(service.delete(ADMIN, "role-1"))
                .expectError(RoleInUseException.class)
                .verify();
        verify(roleRepository, never()).delete(any(), any());
    }

    @Test
    void permissionChangeResyncsEveryHolder() {
        when(roleRepository.findById(tx, "role-1")).thenReturn(Mono.just(SUPPORT_AGENT));
        when(claimsSynchronizer.syncHolders("SUPPORT_AGENT")).thenReturn(Mono.empty());
        when(userRepository.countByRole("SUPPORT_AGENT")).thenReturn(Mono.just(1L));

        StepVerifier.create(service.update(ADMIN, "role-1",
                        new UpdateRoleRequest("Support", List.of("users:read", "orders:read", "vendors:read"))))
                .assertNext(response -> assertThat(response.permissions())
                        .containsExactly("orders:read", "users:read", "vendors:read"))
                .verifyComplete();
        verify(claimsSynchronizer).syncHolders("SUPPORT_AGENT");
    }

    @Test
    void identicalUpdateWritesNothing() {
        when(roleRepository.findById(tx, "role-1")).thenReturn(Mono.just(SUPPORT_AGENT));
        when(userRepository.countByRole("SUPPORT_AGENT")).thenReturn(Mono.just(1L));

        StepVerifier.create(service.update(ADMIN, "role-1",
                        new UpdateRoleRequest("Support", List.of("users:read", "orders:read"))))
                .expectNextCount(1)
                .verifyComplete();
        verify(roleRepository, never()).save(any(), any());
        verify(claimsSynchronizer, never()).syncHolders(anyString());
    }

    @Test
    void catalogListsElevenPermissions() {
        StepVerifier.create(service.catalog().collectList())
                .assertNext(permissions -> {
                    assertThat(permissions).hasSize(11);
                    assertThat(permissions.getFirst().permission()).isEqualTo("users:read");
                    assertThat(permissions.getFirst().resource()).isEqualTo("users");
                    assertThat(permissions.getFirst().action()).isEqualTo("read");
                })
                .verifyComplete();
    }
}
