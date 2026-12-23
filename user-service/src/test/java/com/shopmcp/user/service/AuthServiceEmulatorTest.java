package com.shopmcp.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.google.cloud.firestore.Firestore;
import com.google.firebase.FirebaseApp;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.UserRecord;
import com.shopmcp.user.client.FirebaseIdentityClient;
import com.shopmcp.user.client.NotificationClient;
import com.shopmcp.user.client.dto.IdentityStatus;
import com.shopmcp.user.client.dto.NewIdentity;
import com.shopmcp.user.config.BootstrapAdminProperties;
import com.shopmcp.user.dto.request.FederatedSessionRequest;
import com.shopmcp.user.dto.request.SessionRequest;
import com.shopmcp.user.dto.request.SignupRequest;
import com.shopmcp.user.dto.response.FederatedSessionResponse;
import com.shopmcp.user.exception.EmailNotVerifiedException;
import com.shopmcp.user.repository.FederatedIdentityRepository;
import com.shopmcp.user.repository.RoleAuditRepository;
import com.shopmcp.user.repository.RoleRepository;
import com.shopmcp.user.repository.TransactionRunner;
import com.shopmcp.user.repository.UserRepository;
import com.shopmcp.user.repository.support.FirestoreReactive;
import com.shopmcp.user.support.EmulatorAuth;
import com.shopmcp.user.support.EmulatorFirestore;
import com.shopmcp.user.util.Ids;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@EnabledIfEnvironmentVariable(named = EmulatorFirestore.EMULATOR_HOST_VARIABLE, matches = ".+")
@EnabledIfEnvironmentVariable(named = EmulatorAuth.EMULATOR_HOST_VARIABLE, matches = ".+")
class AuthServiceEmulatorTest {

    private static final String GOOGLE = "google.com";
    private static final String PASSWORD = "Sunrise@2026";
    private static final String FEDERATED_COLLECTION = "federated_identities";
    private static final int BAD_REQUEST = 400;
    private static final int OK = 200;

    private final List<String> createdUids = new ArrayList<>();
    private Firestore firestore;
    private FirebaseApp firebaseApp;
    private FirebaseAuth firebaseAuth;
    private FirebaseIdentityClient identityClient;
    private UserRepository userRepository;
    private AuthService authService;
    private BootstrapService bootstrapService;
    private String suffix;

    @BeforeEach
    void setUp() {
        suffix = Ids.newId().substring(0, 8);
        firestore = EmulatorFirestore.connect();
        firebaseApp = EmulatorAuth.app();
        firebaseAuth = FirebaseAuth.getInstance(firebaseApp);
        identityClient = new FirebaseIdentityClient(firebaseAuth);
        userRepository = new UserRepository(firestore);
        RoleRepository roleRepository = new RoleRepository(firestore);
        PermissionResolver permissionResolver = new PermissionResolver(roleRepository);
        ClaimsSynchronizer claimsSynchronizer = new ClaimsSynchronizer(identityClient, userRepository,
                permissionResolver);
        NotificationClient notificationClient = mock(NotificationClient.class);
        when(notificationClient.send(any())).thenReturn(Mono.empty());
        Clock clock = Clock.systemUTC();
        authService = new AuthService(identityClient, userRepository, new FederatedIdentityRepository(firestore),
                permissionResolver, claimsSynchronizer, new PasswordPolicy(),
                new NotificationPublisher(notificationClient), clock);
        bootstrapService = new BootstrapService(new BootstrapAdminProperties(email("admin"), PASSWORD),
                roleRepository, userRepository, new RoleAuditRepository(firestore), new TransactionRunner(firestore),
                identityClient, claimsSynchronizer, new PasswordPolicy(), clock);
        StepVerifier.create(bootstrapService.seedSystemRoles()).verifyComplete();
    }

    @AfterEach
    void tearDown() throws Exception {
        StepVerifier.create(Flux.fromIterable(createdUids)
                        .concatMap(uid -> identityClient.deleteUser(uid).onErrorResume(error -> Mono.empty())))
                .verifyComplete();
        firebaseApp.delete();
        firestore.close();
    }

    @Test
    void federatedSignInProvisionsVerifiedUserWithAppGeneratedId() {
        String email = email("google");
        String subject = "sub-" + suffix;
        AtomicReference<FederatedSessionResponse> session = new AtomicReference<>();

        StepVerifier.create(authService.establishFederatedSession(google(subject, email)))
                .assertNext(response -> {
                    session.set(response);
                    assertThat(response.created()).isTrue();
                    assertThat(UUID.fromString(response.user().id()).toString()).isEqualTo(response.user().id());
                    assertThat(response.user().email()).isEqualTo(email);
                    assertThat(response.user().roles()).containsExactly("USER");
                    assertThat(response.customToken()).isNotBlank();
                })
                .verifyComplete();
        String uid = session.get().user().id();
        createdUids.add(uid);

        StepVerifier.create(FirestoreReactive.mono(() -> firebaseAuth.getUserAsync(uid)))
                .assertNext(user -> {
                    assertThat(user.getUid()).isEqualTo(uid);
                    assertThat(user.isEmailVerified()).isTrue();
                    assertThat(user.getProviderData()).isEmpty();
                })
                .verifyComplete();
        StepVerifier.create(userRepository.findById(uid))
                .assertNext(user -> {
                    assertThat(user.firstName()).isEqualTo("Asha");
                    assertThat(user.lastLoginAt()).isNotNull();
                })
                .verifyComplete();
        StepVerifier.create(FirestoreReactive.existing(() -> firestore.collection(FEDERATED_COLLECTION)
                        .document(GOOGLE + ":" + subject).get()))
                .assertNext(link -> {
                    assertThat(link.getString("userId")).isEqualTo(uid);
                    assertThat(link.getString("provider")).isEqualTo(GOOGLE);
                    assertThat(link.getString("subject")).isEqualTo(subject);
                    assertThat(link.getString("email")).isEqualTo(email);
                    assertThat(link.getTimestamp("linkedAt")).isNotNull();
                })
                .verifyComplete();
        StepVerifier.create(EmulatorAuth.signInWithCustomToken(session.get().customToken()))
                .assertNext(response -> {
                    assertThat(response.statusCode()).isEqualTo(OK);
                    assertThat(EmulatorAuth.idTokenClaims(response).get("user_id").asString()).isEqualTo(uid);
                    assertThat(EmulatorAuth.idTokenClaims(response).get("roles").get(0).asString())
                            .isEqualTo("USER");
                })
                .verifyComplete();
    }

    @Test
    void secondFederatedSignInReturnsSameUser() {
        String email = email("repeat");
        String subject = "sub-" + suffix;
        AtomicReference<String> firstId = new AtomicReference<>();

        StepVerifier.create(authService.establishFederatedSession(google(subject, email)))
                .assertNext(response -> firstId.set(response.user().id()))
                .verifyComplete();
        createdUids.add(firstId.get());

        StepVerifier.create(authService.establishFederatedSession(google(subject, email)))
                .assertNext(response -> {
                    assertThat(response.created()).isFalse();
                    assertThat(response.user().id()).isEqualTo(firstId.get());
                    assertThat(response.customToken()).isNotBlank();
                })
                .verifyComplete();
    }

    @Test
    void passwordSignInRequiresVerifiedEmail() {
        String email = email("password");
        String uid = signup(email);

        StepVerifier.create(identityClient.status(uid))
                .assertNext(status -> assertThat(status).isEqualTo(new IdentityStatus(uid, false)))
                .verifyComplete();
        StepVerifier.create(authService.establishSession(new SessionRequest(uid, true)))
                .expectError(EmailNotVerifiedException.class)
                .verify();
        StepVerifier.create(authService.establishSession(new SessionRequest(uid, false)))
                .assertNext(response -> assertThat(response.user().id()).isEqualTo(uid))
                .verifyComplete();

        StepVerifier.create(FirestoreReactive.mono(() -> firebaseAuth.updateUserAsync(
                        new UserRecord.UpdateRequest(uid).setEmailVerified(true))))
                .assertNext(user -> assertThat(user.isEmailVerified()).isTrue())
                .verifyComplete();
        StepVerifier.create(authService.establishSession(new SessionRequest(uid, true)))
                .assertNext(response -> assertThat(response.user().id()).isEqualTo(uid))
                .verifyComplete();
    }

    @Test
    void revocationMovesTheSessionValidityForward() {
        String uid = signup(email("revoked"));
        long before = Instant.now().getEpochSecond();

        StepVerifier.create(authService.revokeSessions(uid)).verifyComplete();

        StepVerifier.create(authService.sessionStatus(uid))
                .assertNext(status -> {
                    assertThat(status.tokensValidAfter()).isBetween(before - 1, Instant.now().getEpochSecond());
                    assertThat(status.disabled()).isFalse();
                })
                .verifyComplete();
    }

    @Test
    void federatedSignInClaimsUnverifiedPasswordAccount() {
        String email = email("squatted");
        String uid = signup(email);
        StepVerifier.create(EmulatorAuth.signInWithPassword(email, PASSWORD))
                .assertNext(response -> assertThat(response.statusCode()).isEqualTo(OK))
                .verifyComplete();

        StepVerifier.create(authService.establishFederatedSession(google("sub-" + suffix, email)))
                .assertNext(response -> {
                    assertThat(response.created()).isFalse();
                    assertThat(response.user().id()).isEqualTo(uid);
                })
                .verifyComplete();

        StepVerifier.create(identityClient.status(uid))
                .assertNext(status -> assertThat(status.emailVerified()).isTrue())
                .verifyComplete();
        StepVerifier.create(EmulatorAuth.signInWithPassword(email, PASSWORD))
                .assertNext(response -> assertThat(response.statusCode()).isEqualTo(BAD_REQUEST))
                .verifyComplete();
    }

    @Test
    void bootstrapAdminIsCreatedVerified() {
        StepVerifier.create(bootstrapService.bootstrapAdmin()).verifyComplete();

        AtomicReference<String> uid = new AtomicReference<>();
        StepVerifier.create(identityClient.findByEmail(email("admin")))
                .assertNext(status -> {
                    uid.set(status.uid());
                    assertThat(status.emailVerified()).isTrue();
                })
                .verifyComplete();
        createdUids.add(uid.get());
        StepVerifier.create(userRepository.findById(uid.get()))
                .assertNext(user -> assertThat(user.isAdmin()).isTrue())
                .verifyComplete();
    }

    @Test
    void bootstrapMarksExistingAdminVerified() {
        String uid = Ids.newId();
        createdUids.add(uid);
        StepVerifier.create(identityClient.createUser(NewIdentity.withPassword(uid, email("admin"), PASSWORD,
                        BootstrapService.ADMIN_FIRST_NAME, false)))
                .expectNext(uid)
                .verifyComplete();

        StepVerifier.create(bootstrapService.bootstrapAdmin()).verifyComplete();
        StepVerifier.create(identityClient.status(uid))
                .assertNext(status -> assertThat(status.emailVerified()).isTrue())
                .verifyComplete();

        StepVerifier.create(FirestoreReactive.mono(() -> firebaseAuth.updateUserAsync(
                        new UserRecord.UpdateRequest(uid).setEmailVerified(false))).then())
                .verifyComplete();
        StepVerifier.create(bootstrapService.bootstrapAdmin()).verifyComplete();
        StepVerifier.create(identityClient.status(uid))
                .assertNext(status -> assertThat(status.emailVerified()).isTrue())
                .verifyComplete();
    }

    private String signup(String email) {
        AtomicReference<String> uid = new AtomicReference<>();
        StepVerifier.create(authService.signup(new SignupRequest("Asha", "Rao", email, PASSWORD, null)))
                .assertNext(response -> uid.set(response.id()))
                .verifyComplete();
        createdUids.add(uid.get());
        return uid.get();
    }

    private String email(String label) {
        return label + "-" + suffix + "@example.com";
    }

    private static FederatedSessionRequest google(String subject, String email) {
        return new FederatedSessionRequest(GOOGLE, subject, email, true, "Asha", "Rao");
    }
}
