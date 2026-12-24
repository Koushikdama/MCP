package com.shopmcp.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.user.client.FirebaseIdentityClient;
import com.shopmcp.user.client.dto.IdentityStatus;
import com.shopmcp.user.client.dto.NewIdentity;
import com.shopmcp.user.client.dto.SessionValidity;
import com.shopmcp.user.dto.request.SessionRequest;
import com.shopmcp.user.dto.request.SignupRequest;
import com.shopmcp.user.entity.User;
import com.shopmcp.user.entity.UserStatus;
import com.shopmcp.user.exception.AccountDisabledException;
import com.shopmcp.user.exception.DownstreamUnavailableException;
import com.shopmcp.user.exception.EmailAlreadyExistsException;
import com.shopmcp.user.exception.EmailNotVerifiedException;
import com.shopmcp.user.exception.UserNotFoundException;
import com.shopmcp.user.exception.WeakPasswordException;
import com.shopmcp.user.repository.FederatedIdentityRepository;
import com.shopmcp.user.repository.UserRepository;
import com.shopmcp.user.support.Users;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-14T10:15:30Z");
    private static final String PASSWORD = "Sunrise@2026";

    @Mock
    private FirebaseIdentityClient identityClient;
    @Mock
    private UserRepository userRepository;
    @Mock
    private FederatedIdentityRepository federatedIdentityRepository;
    @Mock
    private PermissionResolver permissionResolver;
    @Mock
    private ClaimsSynchronizer claimsSynchronizer;
    @Mock
    private NotificationPublisher notificationPublisher;

    private AuthService authService;

    @BeforeEach
    void setUp() {
        authService = new AuthService(identityClient, userRepository, federatedIdentityRepository,
                permissionResolver, claimsSynchronizer, new PasswordPolicy(), notificationPublisher,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void signupCreatesIdentityClaimsAndDocument() {
        when(identityClient.createUser(any())).thenAnswer(call -> Mono.just(call.<NewIdentity>getArgument(0).uid()));
        when(identityClient.setClaims(anyString(), anyList(), anyList())).thenReturn(Mono.empty());
        when(userRepository.create(any())).thenReturn(Mono.empty());
        when(notificationPublisher.welcome(any())).thenReturn(Mono.empty());

        StepVerifier.create(authService.signup(signup("Asha@Example.com ", PASSWORD)))
                .assertNext(response -> {
                    assertThat(response.email()).isEqualTo("asha@example.com");
                    assertThat(response.roles()).containsExactly("USER");
                    assertThat(response.permissions()).isEmpty();
                    assertThat(response.status()).isEqualTo(UserStatus.ACTIVE);
                })
                .verifyComplete();

        ArgumentCaptor<User> created = ArgumentCaptor.forClass(User.class);
        verify(userRepository).create(created.capture());
        verify(identityClient).setClaims(created.getValue().id(), List.of("USER"), List.of());
        verify(notificationPublisher).welcome(created.getValue());
        ArgumentCaptor<NewIdentity> identity = ArgumentCaptor.forClass(NewIdentity.class);
        verify(identityClient).createUser(identity.capture());
        assertThat(identity.getValue().emailVerified()).isFalse();
        assertThat(identity.getValue().password()).isEqualTo(PASSWORD);
        assertThat(identity.getValue().toString()).doesNotContain(PASSWORD);
    }

    @Test
    void signupRejectsWeakPasswordBeforeCallingFirebase() {
        StepVerifier.create(authService.signup(signup("asha@example.com", "short1")))
                .expectError(WeakPasswordException.class)
                .verify();
        StepVerifier.create(authService.signup(signup("asha@example.com", "onlyletters")))
                .expectError(WeakPasswordException.class)
                .verify();
        verify(identityClient, never()).createUser(any());
    }

    @Test
    void signupWithRegisteredEmailIsConflictWithoutCompensation() {
        when(identityClient.createUser(any())).thenReturn(Mono.error(new EmailAlreadyExistsException()));

        StepVerifier.create(authService.signup(signup("asha@example.com", PASSWORD)))
                .expectError(EmailAlreadyExistsException.class)
                .verify();
        verify(identityClient, never()).deleteUser(anyString());
    }

    @Test
    void signupDeletesFirebaseAccountWhenFirestoreFails() {
        when(identityClient.createUser(any())).thenAnswer(call -> Mono.just(call.<NewIdentity>getArgument(0).uid()));
        when(identityClient.setClaims(anyString(), anyList(), anyList())).thenReturn(Mono.empty());
        when(userRepository.create(any())).thenReturn(Mono.error(new DownstreamUnavailableException("firestore",
                new IllegalStateException("down"))));
        when(identityClient.deleteUser(anyString())).thenReturn(Mono.empty());

        StepVerifier.create(authService.signup(signup("asha@example.com", PASSWORD)))
                .expectError(DownstreamUnavailableException.class)
                .verify();
        ArgumentCaptor<NewIdentity> identity = ArgumentCaptor.forClass(NewIdentity.class);
        verify(identityClient).createUser(identity.capture());
        verify(identityClient).deleteUser(identity.getValue().uid());
        verify(notificationPublisher, never()).welcome(any());
    }

    @Test
    void signupFinishesWhenTheCallerDisconnects() {
        Sinks.Empty<Void> claims = Sinks.empty();
        AtomicBoolean stored = new AtomicBoolean();
        when(identityClient.createUser(any())).thenAnswer(call -> Mono.just(call.<NewIdentity>getArgument(0).uid()));
        when(identityClient.setClaims(anyString(), anyList(), anyList())).thenReturn(claims.asMono());
        when(userRepository.create(any())).thenReturn(Mono.fromRunnable(() -> stored.set(true)));
        when(notificationPublisher.welcome(any())).thenReturn(Mono.empty());

        authService.signup(signup("asha@example.com", PASSWORD)).subscribe().dispose();
        assertThat(stored).isFalse();
        claims.tryEmitEmpty();

        assertThat(stored).isTrue();
        verify(notificationPublisher).welcome(any());
    }

    @Test
    void signInSessionReturnsEffectivePermissionsAndRecordsLogin() {
        User user = Users.user("user-1", UserStatus.ACTIVE, List.of("USER", "SUPPORT_AGENT"));
        when(userRepository.findById("user-1")).thenReturn(Mono.just(user));
        when(identityClient.status("user-1")).thenReturn(Mono.just(new IdentityStatus("user-1", true)));
        when(userRepository.recordLogin(eq("user-1"), any())).thenReturn(Mono.empty());
        when(permissionResolver.load()).thenReturn(Mono.just(new RolePermissions(
                Map.of("SUPPORT_AGENT", Set.of("users:read", "orders:read")))));

        StepVerifier.create(authService.establishSession(new SessionRequest("user-1", true)))
                .assertNext(response -> {
                    assertThat(response.claimsChanged()).isFalse();
                    assertThat(response.user().id()).isEqualTo("user-1");
                    assertThat(response.user().email()).isEqualTo("user-1@example.com");
                    assertThat(response.user().roles()).containsExactly("USER", "SUPPORT_AGENT");
                    assertThat(response.user().permissions()).containsExactly("orders:read", "users:read");
                })
                .verifyComplete();
        verify(userRepository).recordLogin("user-1", NOW);
        verify(claimsSynchronizer, never()).push(any(), any());
    }

    @Test
    void refreshSessionDoesNotRecordLogin() {
        when(userRepository.findById("user-1")).thenReturn(Mono.just(Users.customer("user-1")));
        when(permissionResolver.load()).thenReturn(Mono.just(new RolePermissions(Map.of())));

        StepVerifier.create(authService.establishSession(new SessionRequest("user-1", false)))
                .assertNext(response -> {
                    assertThat(response.claimsChanged()).isFalse();
                    assertThat(response.user().roles()).containsExactly("USER");
                })
                .verifyComplete();
        verify(userRepository, never()).recordLogin(anyString(), any());
        verify(identityClient, never()).status(anyString());
    }

    @Test
    void unverifiedPasswordSignInIsRejected() {
        when(userRepository.findById("user-1")).thenReturn(Mono.just(Users.customer("user-1")));
        when(identityClient.status("user-1")).thenReturn(Mono.just(new IdentityStatus("user-1", false)));

        StepVerifier.create(authService.establishSession(new SessionRequest("user-1", true)))
                .expectErrorSatisfies(error -> {
                    assertThat(error).isInstanceOf(EmailNotVerifiedException.class);
                    assertThat(((EmailNotVerifiedException) error).getCode()).isEqualTo("EMAIL_NOT_VERIFIED");
                    assertThat(((EmailNotVerifiedException) error).getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(((EmailNotVerifiedException) error).getTitle()).isEqualTo("Email not verified");
                    assertThat(error.getMessage()).isEqualTo("Verify your email address before signing in. "
                            + "Check your inbox for the verification link.");
                })
                .verify();
        verify(userRepository, never()).recordLogin(anyString(), any());
        verify(permissionResolver, never()).load();
    }

    @Test
    void refreshOfUnverifiedAccountIsNotChecked() {
        when(userRepository.findById("user-1")).thenReturn(Mono.just(Users.customer("user-1")));
        when(permissionResolver.load()).thenReturn(Mono.just(new RolePermissions(Map.of())));

        StepVerifier.create(authService.establishSession(new SessionRequest("user-1", false)))
                .assertNext(response -> assertThat(response.user().id()).isEqualTo("user-1"))
                .verifyComplete();
        verify(identityClient, never()).status(anyString());
    }

    @Test
    void staleClaimsArePushedAndReportedAsChanged() {
        User stale = new User("user-1", "asha@example.com", "Asha", null, null, UserStatus.ACTIVE,
                List.of("USER", "VENDOR"), null, true, 0, NOW, NOW);
        when(userRepository.findById("user-1")).thenReturn(Mono.just(stale));
        when(permissionResolver.load()).thenReturn(Mono.just(new RolePermissions(Map.of())));
        when(claimsSynchronizer.push(eq(stale), any())).thenReturn(Mono.just(true));

        StepVerifier.create(authService.establishSession(new SessionRequest("user-1", false)))
                .assertNext(response -> {
                    assertThat(response.claimsChanged()).isTrue();
                    assertThat(response.user().roles()).containsExactly("USER", "VENDOR");
                })
                .verifyComplete();
        verify(claimsSynchronizer).push(eq(stale), any());
    }

    @Test
    void failedClaimsPushIsNotReportedAsChanged() {
        User stale = new User("user-1", "asha@example.com", "Asha", null, null, UserStatus.ACTIVE,
                List.of("USER"), null, true, 0, NOW, NOW);
        when(userRepository.findById("user-1")).thenReturn(Mono.just(stale));
        when(permissionResolver.load()).thenReturn(Mono.just(new RolePermissions(Map.of())));
        when(claimsSynchronizer.push(eq(stale), any())).thenReturn(Mono.just(false));

        StepVerifier.create(authService.establishSession(new SessionRequest("user-1", false)))
                .assertNext(response -> assertThat(response.claimsChanged()).isFalse())
                .verifyComplete();
    }

    @Test
    void disabledAccountIsRefused() {
        when(userRepository.findById("user-1"))
                .thenReturn(Mono.just(Users.user("user-1", UserStatus.DISABLED, List.of("USER"))));

        StepVerifier.create(authService.establishSession(new SessionRequest("user-1", true)))
                .expectError(AccountDisabledException.class)
                .verify();
        verify(userRepository, never()).recordLogin(anyString(), any());
        verify(identityClient, never()).status(anyString());
    }

    @Test
    void missingUserIsNotFound() {
        when(userRepository.findById("ghost")).thenReturn(Mono.empty());

        StepVerifier.create(authService.establishSession(new SessionRequest("ghost", true)))
                .expectError(UserNotFoundException.class)
                .verify();
    }

    @Test
    void sessionStatusReportsValidityAndDisabledFlag() {
        when(identityClient.sessionValidity("user-1")).thenReturn(Mono.just(new SessionValidity(1_798_000_000L,
                true)));

        StepVerifier.create(authService.sessionStatus("user-1"))
                .assertNext(status -> {
                    assertThat(status.tokensValidAfter()).isEqualTo(1_798_000_000L);
                    assertThat(status.disabled()).isTrue();
                })
                .verifyComplete();
    }

    @Test
    void sessionStatusOfAMissingUserFails() {
        when(identityClient.sessionValidity("ghost")).thenReturn(Mono.error(new UserNotFoundException("ghost")));

        StepVerifier.create(authService.sessionStatus("ghost"))
                .expectError(UserNotFoundException.class)
                .verify();
    }

    @Test
    void revocationIgnoresMissingIdentity() {
        when(identityClient.revokeRefreshTokens("user-1")).thenReturn(Mono.error(new UserNotFoundException("user-1")));

        StepVerifier.create(authService.revokeSessions("user-1")).verifyComplete();
    }

    @Test
    void revocationPropagatesOtherFailures() {
        when(identityClient.revokeRefreshTokens("user-1")).thenReturn(Mono.error(new DownstreamUnavailableException(
                "firebase-auth", new IllegalStateException("down"))));

        StepVerifier.create(authService.revokeSessions("user-1"))
                .expectError(DownstreamUnavailableException.class)
                .verify();
    }

    private static SignupRequest signup(String email, String password) {
        return new SignupRequest("Asha", "Rao", email, password, "+919876543210");
    }
}
