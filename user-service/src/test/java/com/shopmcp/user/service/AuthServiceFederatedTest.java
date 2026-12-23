package com.shopmcp.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.shopmcp.user.client.FirebaseIdentityClient;
import com.shopmcp.user.client.dto.IdentityStatus;
import com.shopmcp.user.client.dto.NewIdentity;
import com.shopmcp.user.dto.request.FederatedSessionRequest;
import com.shopmcp.user.entity.FederatedIdentity;
import com.shopmcp.user.entity.User;
import com.shopmcp.user.entity.UserStatus;
import com.shopmcp.user.exception.AccountDisabledException;
import com.shopmcp.user.exception.DownstreamUnavailableException;
import com.shopmcp.user.exception.EmailNotVerifiedException;
import com.shopmcp.user.exception.UserNotFoundException;
import com.shopmcp.user.exception.ValidationException;
import com.shopmcp.user.repository.FederatedIdentityRepository;
import com.shopmcp.user.repository.UserRepository;
import com.shopmcp.user.support.Users;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
class AuthServiceFederatedTest {

    private static final Instant NOW = Instant.parse("2026-10-14T10:15:30Z");
    private static final String GOOGLE = "google.com";
    private static final String SUBJECT = "109876543210987654321";
    private static final String EMAIL = "asha@example.com";
    private static final String CUSTOM_TOKEN = "custom-token-value";
    private static final int SECRET_BYTES = 32;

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
    void existingLinkSignsInLinkedUser() {
        User user = Users.customer("user-1");
        when(federatedIdentityRepository.find(GOOGLE, SUBJECT)).thenReturn(Mono.just(link("user-1")));
        when(userRepository.findById("user-1")).thenReturn(Mono.just(user));
        stubSession("user-1");

        StepVerifier.create(authService.establishFederatedSession(request(EMAIL, true, "Asha", "Rao")))
                .assertNext(response -> {
                    assertThat(response.customToken()).isEqualTo(CUSTOM_TOKEN);
                    assertThat(response.created()).isFalse();
                    assertThat(response.user().id()).isEqualTo("user-1");
                    assertThat(response.user().roles()).containsExactly("USER");
                    assertThat(response.toString()).doesNotContain(CUSTOM_TOKEN);
                })
                .verifyComplete();
        verify(userRepository).recordLogin("user-1", NOW);
        verify(identityClient, never()).findByEmail(anyString());
        verify(identityClient, never()).createUser(any());
        verify(identityClient, never()).status(anyString());
        verify(federatedIdentityRepository, never()).link(any());
    }

    @Test
    void verifiedAccountWithSameEmailIsLinked() {
        User user = Users.customer("user-1");
        when(federatedIdentityRepository.find(GOOGLE, SUBJECT)).thenReturn(Mono.empty());
        when(identityClient.findByEmail(EMAIL)).thenReturn(Mono.just(new IdentityStatus("user-1", true)));
        when(userRepository.findById("user-1")).thenReturn(Mono.just(user));
        when(federatedIdentityRepository.link(any())).thenAnswer(call -> Mono.just(call.getArgument(0)));
        stubSession("user-1");

        StepVerifier.create(authService.establishFederatedSession(request(" Asha@Example.COM", true, "Asha", null)))
                .assertNext(response -> {
                    assertThat(response.created()).isFalse();
                    assertThat(response.user().id()).isEqualTo("user-1");
                })
                .verifyComplete();
        ArgumentCaptor<FederatedIdentity> linked = ArgumentCaptor.forClass(FederatedIdentity.class);
        verify(federatedIdentityRepository).link(linked.capture());
        assertThat(linked.getValue()).isEqualTo(new FederatedIdentity("user-1", GOOGLE, SUBJECT, EMAIL, NOW));
        verify(identityClient, never()).verifyEmailAndReplacePassword(anyString(), anyString());
        verify(identityClient, never()).revokeRefreshTokens(anyString());
        verify(identityClient, never()).createUser(any());
    }

    @Test
    void unverifiedAccountWithSameEmailIsClaimedBeforeLinking() {
        User user = Users.customer("user-1");
        when(federatedIdentityRepository.find(GOOGLE, SUBJECT)).thenReturn(Mono.empty());
        when(identityClient.findByEmail(EMAIL)).thenReturn(Mono.just(new IdentityStatus("user-1", false)));
        when(userRepository.findById("user-1")).thenReturn(Mono.just(user));
        when(identityClient.verifyEmailAndReplacePassword(eq("user-1"), anyString())).thenReturn(Mono.empty());
        when(identityClient.revokeRefreshTokens("user-1")).thenReturn(Mono.empty());
        when(federatedIdentityRepository.link(any())).thenAnswer(call -> Mono.just(call.getArgument(0)));
        stubSession("user-1");

        StepVerifier.create(authService.establishFederatedSession(request(EMAIL, true, "Asha", "Rao")))
                .assertNext(response -> {
                    assertThat(response.created()).isFalse();
                    assertThat(response.user().id()).isEqualTo("user-1");
                })
                .verifyComplete();
        ArgumentCaptor<String> secret = ArgumentCaptor.forClass(String.class);
        InOrder order = inOrder(identityClient, federatedIdentityRepository);
        order.verify(identityClient).verifyEmailAndReplacePassword(eq("user-1"), secret.capture());
        order.verify(identityClient).revokeRefreshTokens("user-1");
        order.verify(federatedIdentityRepository).link(any());
        assertThat(Base64.getDecoder().decode(secret.getValue())).hasSize(SECRET_BYTES);
    }

    @Test
    void unknownEmailProvisionsVerifiedPasswordlessUser() {
        when(federatedIdentityRepository.find(GOOGLE, SUBJECT)).thenReturn(Mono.empty());
        when(identityClient.findByEmail(EMAIL)).thenReturn(Mono.empty());
        when(identityClient.createUser(any())).thenAnswer(call -> Mono.just(call.<NewIdentity>getArgument(0).uid()));
        when(identityClient.setClaims(anyString(), anyList(), anyList())).thenReturn(Mono.empty());
        when(userRepository.create(any())).thenReturn(Mono.empty());
        when(notificationPublisher.welcome(any())).thenReturn(Mono.empty());
        when(federatedIdentityRepository.link(any())).thenAnswer(call -> Mono.just(call.getArgument(0)));
        when(permissionResolver.load()).thenReturn(Mono.just(new RolePermissions(Map.of())));
        when(userRepository.recordLogin(anyString(), eq(NOW))).thenReturn(Mono.empty());
        when(identityClient.createCustomToken(anyString())).thenReturn(Mono.just(CUSTOM_TOKEN));

        StepVerifier.create(authService.establishFederatedSession(request(EMAIL, true, " Asha ", " Rao ")))
                .assertNext(response -> {
                    assertThat(response.created()).isTrue();
                    assertThat(response.customToken()).isEqualTo(CUSTOM_TOKEN);
                    assertThat(response.user().email()).isEqualTo(EMAIL);
                    assertThat(response.user().firstName()).isEqualTo("Asha");
                    assertThat(response.user().lastName()).isEqualTo("Rao");
                    assertThat(response.user().roles()).containsExactly("USER");
                })
                .verifyComplete();

        ArgumentCaptor<NewIdentity> identity = ArgumentCaptor.forClass(NewIdentity.class);
        verify(identityClient).createUser(identity.capture());
        String uid = identity.getValue().uid();
        assertThat(UUID.fromString(uid).toString()).isEqualTo(uid);
        assertThat(identity.getValue().password()).isNull();
        assertThat(identity.getValue().hasPassword()).isFalse();
        assertThat(identity.getValue().emailVerified()).isTrue();
        assertThat(identity.getValue().email()).isEqualTo(EMAIL);
        ArgumentCaptor<User> created = ArgumentCaptor.forClass(User.class);
        verify(userRepository).create(created.capture());
        assertThat(created.getValue().id()).isEqualTo(uid);
        assertThat(created.getValue().phone()).isNull();
        assertThat(created.getValue().status()).isEqualTo(UserStatus.ACTIVE);
        verify(identityClient).setClaims(uid, List.of("USER"), List.of());
        verify(notificationPublisher).welcome(created.getValue());
        verify(federatedIdentityRepository).link(new FederatedIdentity(uid, GOOGLE, SUBJECT, EMAIL, NOW));
        verify(userRepository).recordLogin(uid, NOW);
        verify(identityClient).createCustomToken(uid);
    }

    @Test
    void blankFirstNameFallsBackToEmailLocalPart() {
        when(federatedIdentityRepository.find(GOOGLE, SUBJECT)).thenReturn(Mono.empty());
        when(identityClient.findByEmail(EMAIL)).thenReturn(Mono.empty());
        when(identityClient.createUser(any())).thenAnswer(call -> Mono.just(call.<NewIdentity>getArgument(0).uid()));
        when(identityClient.setClaims(anyString(), anyList(), anyList())).thenReturn(Mono.empty());
        when(userRepository.create(any())).thenReturn(Mono.empty());
        when(notificationPublisher.welcome(any())).thenReturn(Mono.empty());
        when(federatedIdentityRepository.link(any())).thenAnswer(call -> Mono.just(call.getArgument(0)));
        when(permissionResolver.load()).thenReturn(Mono.just(new RolePermissions(Map.of())));
        when(userRepository.recordLogin(anyString(), eq(NOW))).thenReturn(Mono.empty());
        when(identityClient.createCustomToken(anyString())).thenReturn(Mono.just(CUSTOM_TOKEN));

        StepVerifier.create(authService.establishFederatedSession(request(EMAIL, true, "  ", null)))
                .assertNext(response -> {
                    assertThat(response.user().firstName()).isEqualTo("asha");
                    assertThat(response.user().lastName()).isNull();
                })
                .verifyComplete();
        ArgumentCaptor<NewIdentity> identity = ArgumentCaptor.forClass(NewIdentity.class);
        verify(identityClient).createUser(identity.capture());
        assertThat(identity.getValue().displayName()).isEqualTo("asha");
    }

    @Test
    void provisioningFailureDeletesFirebaseAccountAndDoesNotLink() {
        when(federatedIdentityRepository.find(GOOGLE, SUBJECT)).thenReturn(Mono.empty());
        when(identityClient.findByEmail(EMAIL)).thenReturn(Mono.empty());
        when(identityClient.createUser(any())).thenAnswer(call -> Mono.just(call.<NewIdentity>getArgument(0).uid()));
        when(identityClient.setClaims(anyString(), anyList(), anyList())).thenReturn(Mono.empty());
        when(userRepository.create(any())).thenReturn(Mono.error(new DownstreamUnavailableException("firestore",
                new IllegalStateException("down"))));
        when(identityClient.deleteUser(anyString())).thenReturn(Mono.empty());

        StepVerifier.create(authService.establishFederatedSession(request(EMAIL, true, "Asha", null)))
                .expectError(DownstreamUnavailableException.class)
                .verify();
        ArgumentCaptor<NewIdentity> identity = ArgumentCaptor.forClass(NewIdentity.class);
        verify(identityClient).createUser(identity.capture());
        verify(identityClient).deleteUser(identity.getValue().uid());
        verify(federatedIdentityRepository, never()).link(any());
        verify(notificationPublisher, never()).welcome(any());
        verify(identityClient, never()).createCustomToken(anyString());
    }

    @Test
    void disabledLinkedAccountIsRefused() {
        when(federatedIdentityRepository.find(GOOGLE, SUBJECT)).thenReturn(Mono.just(link("user-1")));
        when(userRepository.findById("user-1"))
                .thenReturn(Mono.just(Users.user("user-1", UserStatus.DISABLED, List.of("USER"))));

        StepVerifier.create(authService.establishFederatedSession(request(EMAIL, true, "Asha", "Rao")))
                .expectError(AccountDisabledException.class)
                .verify();
        verify(userRepository, never()).recordLogin(anyString(), any());
        verify(identityClient, never()).createCustomToken(anyString());
    }

    @Test
    void linkToMissingProfileIsNotFound() {
        when(federatedIdentityRepository.find(GOOGLE, SUBJECT)).thenReturn(Mono.just(link("user-1")));
        when(userRepository.findById("user-1")).thenReturn(Mono.empty());

        StepVerifier.create(authService.establishFederatedSession(request(EMAIL, true, "Asha", "Rao")))
                .expectError(UserNotFoundException.class)
                .verify();
        verify(identityClient, never()).createCustomToken(anyString());
    }

    @Test
    void unverifiedGoogleEmailIsRejected() {
        StepVerifier.create(authService.establishFederatedSession(request(EMAIL, false, "Asha", "Rao")))
                .expectError(EmailNotVerifiedException.class)
                .verify();
        verifyNoInteractions(federatedIdentityRepository, identityClient, userRepository);
    }

    @Test
    void unsupportedProviderIsValidationFailure() {
        FederatedSessionRequest request = new FederatedSessionRequest("facebook.com", SUBJECT, EMAIL, true, "Asha",
                null);

        StepVerifier.create(authService.establishFederatedSession(request))
                .expectErrorSatisfies(error -> {
                    assertThat(error).isInstanceOf(ValidationException.class);
                    assertThat(((ValidationException) error).getCode()).isEqualTo("VALIDATION_FAILED");
                })
                .verify();
        verifyNoInteractions(federatedIdentityRepository, identityClient, userRepository);
    }

    private void stubSession(String uid) {
        when(permissionResolver.load()).thenReturn(Mono.just(new RolePermissions(Map.of())));
        when(userRepository.recordLogin(uid, NOW)).thenReturn(Mono.empty());
        when(identityClient.createCustomToken(uid)).thenReturn(Mono.just(CUSTOM_TOKEN));
    }

    private static FederatedIdentity link(String userId) {
        return new FederatedIdentity(userId, GOOGLE, SUBJECT, EMAIL, NOW);
    }

    private static FederatedSessionRequest request(String email, boolean emailVerified, String firstName,
                                                   String lastName) {
        return new FederatedSessionRequest(GOOGLE, SUBJECT, email, emailVerified, firstName, lastName);
    }
}
