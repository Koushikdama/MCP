package com.shopmcp.user.service;

import com.shopmcp.user.client.FirebaseIdentityClient;
import com.shopmcp.user.client.dto.IdentityStatus;
import com.shopmcp.user.client.dto.NewIdentity;
import com.shopmcp.user.dto.request.FederatedSessionRequest;
import com.shopmcp.user.dto.request.SessionRequest;
import com.shopmcp.user.dto.request.SignupRequest;
import com.shopmcp.user.dto.response.FederatedSessionResponse;
import com.shopmcp.user.dto.response.SessionResponse;
import com.shopmcp.user.dto.response.SessionStatusResponse;
import com.shopmcp.user.dto.response.UserResponse;
import com.shopmcp.user.entity.FederatedIdentity;
import com.shopmcp.user.entity.User;
import com.shopmcp.user.exception.AccountDisabledException;
import com.shopmcp.user.exception.EmailNotVerifiedException;
import com.shopmcp.user.exception.UserNotFoundException;
import com.shopmcp.user.exception.ValidationException;
import com.shopmcp.user.mapper.UserMapper;
import com.shopmcp.user.repository.FederatedIdentityRepository;
import com.shopmcp.user.repository.UserRepository;
import com.shopmcp.user.security.SystemRole;
import com.shopmcp.user.util.Ids;
import com.shopmcp.user.util.Secrets;
import java.time.Clock;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class AuthService {

    static final String PROVIDER_FIELD = "provider";
    static final String UNSUPPORTED_PROVIDER = "Only " + FederatedIdentity.GOOGLE_PROVIDER + " sign-in is supported.";
    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final String USER_ID = "userId";

    private final FirebaseIdentityClient identityClient;
    private final UserRepository userRepository;
    private final FederatedIdentityRepository federatedIdentityRepository;
    private final PermissionResolver permissionResolver;
    private final ClaimsSynchronizer claimsSynchronizer;
    private final PasswordPolicy passwordPolicy;
    private final NotificationPublisher notificationPublisher;
    private final Clock clock;

    public AuthService(FirebaseIdentityClient identityClient, UserRepository userRepository,
                       FederatedIdentityRepository federatedIdentityRepository, PermissionResolver permissionResolver,
                       ClaimsSynchronizer claimsSynchronizer, PasswordPolicy passwordPolicy,
                       NotificationPublisher notificationPublisher, Clock clock) {
        this.identityClient = identityClient;
        this.userRepository = userRepository;
        this.federatedIdentityRepository = federatedIdentityRepository;
        this.permissionResolver = permissionResolver;
        this.claimsSynchronizer = claimsSynchronizer;
        this.passwordPolicy = passwordPolicy;
        this.notificationPublisher = notificationPublisher;
        this.clock = clock;
    }

    public Mono<UserResponse> signup(SignupRequest request) {
        String email = Emails.normalize(request.email());
        return passwordPolicy.check(request.password(), email).then(Mono.defer(() -> {
            User user = User.newUser(Ids.newId(), email, request.firstName().trim(),
                    Texts.trimToNull(request.lastName()), request.phone(), List.of(SystemRole.USER.name()),
                    clock.instant());
            NewIdentity identity = NewIdentity.withPassword(user.id(), email, request.password(), user.displayName(),
                    false);
            return provision(user, identity).map(created -> {
                log.atInfo().setMessage("User signed up").addKeyValue(USER_ID, created.id()).log();
                return UserMapper.toUserResponse(created, List.of());
            });
        }));
    }

    public Mono<SessionResponse> establishSession(SessionRequest request) {
        return existingUser(request.userId())
                .flatMap(AuthService::active)
                .flatMap(user -> request.signIn() ? emailVerified(user) : Mono.just(user))
                .flatMap(user -> session(user, request.signIn()))
                .doOnNext(response -> log.atInfo().setMessage("Session established")
                        .addKeyValue(USER_ID, response.user().id())
                        .addKeyValue("signIn", request.signIn())
                        .addKeyValue("claimsChanged", response.claimsChanged())
                        .log());
    }

    public Mono<FederatedSessionResponse> establishFederatedSession(FederatedSessionRequest request) {
        if (!FederatedIdentity.GOOGLE_PROVIDER.equals(request.provider())) {
            return Mono.error(new ValidationException(PROVIDER_FIELD, UNSUPPORTED_PROVIDER, request.provider()));
        }
        if (!request.emailVerified()) {
            return Mono.error(new EmailNotVerifiedException());
        }
        String email = Emails.normalize(request.email());
        return federatedIdentityRepository.find(request.provider(), request.subject())
                .flatMap(link -> existingUser(link.userId()).map(user -> new ResolvedAccount(user, false)))
                .switchIfEmpty(Mono.defer(() -> resolveByEmail(request, email)))
                .flatMap(account -> active(account.user())
                        .flatMap(user -> session(user, true))
                        .flatMap(session -> identityClient.createCustomToken(session.user().id())
                                .map(token -> new FederatedSessionResponse(token, session.user(),
                                        account.created()))))
                .doOnNext(response -> log.atInfo().setMessage("Federated session established")
                        .addKeyValue(USER_ID, response.user().id())
                        .addKeyValue(PROVIDER_FIELD, request.provider())
                        .addKeyValue("created", response.created())
                        .log());
    }

    public Mono<SessionStatusResponse> sessionStatus(String userId) {
        return identityClient.sessionValidity(userId)
                .map(validity -> new SessionStatusResponse(validity.tokensValidAfterEpochSeconds(),
                        validity.disabled()));
    }

    public Mono<Void> revokeSessions(String userId) {
        return identityClient.revokeRefreshTokens(userId)
                .onErrorResume(UserNotFoundException.class, notFound -> Mono.empty());
    }

    private Mono<ResolvedAccount> resolveByEmail(FederatedSessionRequest request, String email) {
        return identityClient.findByEmail(email)
                .flatMap(identity -> existingUser(identity.uid())
                        .flatMap(user -> claimed(identity)
                                .then(Mono.defer(() -> link(request, email, user.id())))
                                .thenReturn(new ResolvedAccount(user, false))))
                .switchIfEmpty(Mono.defer(() -> createFederatedUser(request, email)));
    }

    private Mono<Void> claimed(IdentityStatus identity) {
        if (identity.emailVerified()) {
            return Mono.empty();
        }
        String uid = identity.uid();
        return Mono.defer(() -> identityClient.verifyEmailAndReplacePassword(uid, Secrets.randomSecret()))
                .then(Mono.defer(() -> identityClient.revokeRefreshTokens(uid)))
                .doOnSuccess(done -> log.atWarn()
                        .setMessage("Unverified password account claimed by federated sign-in, "
                                + "password replaced and sessions revoked")
                        .addKeyValue(USER_ID, uid)
                        .log());
    }

    private Mono<ResolvedAccount> createFederatedUser(FederatedSessionRequest request, String email) {
        return Mono.defer(() -> {
            String firstName = Texts.trimToNull(request.firstName());
            User user = User.newUser(Ids.newId(), email, firstName == null ? Emails.localPart(email) : firstName,
                    Texts.trimToNull(request.lastName()), null, List.of(SystemRole.USER.name()), clock.instant());
            return provision(user, NewIdentity.federated(user.id(), email, user.displayName()))
                    .flatMap(created -> link(request, email, created.id()).thenReturn(created))
                    .map(created -> {
                        log.atInfo().setMessage("User signed up")
                                .addKeyValue(USER_ID, created.id())
                                .addKeyValue(PROVIDER_FIELD, request.provider())
                                .log();
                        return new ResolvedAccount(created, true);
                    });
        });
    }

    private Mono<FederatedIdentity> link(FederatedSessionRequest request, String email, String userId) {
        return Mono.defer(() -> federatedIdentityRepository.link(new FederatedIdentity(userId, request.provider(),
                request.subject(), email, clock.instant())));
    }

    private Mono<User> provision(User user, NewIdentity identity) {
        return Mono.defer(() -> identityClient.createUser(identity)
                .then(Mono.defer(() -> completeSignup(user))
                        .onErrorResume(error -> compensateSignup(user.id(), error)))
                .then(Mono.defer(() -> notificationPublisher.welcome(user)))
                .thenReturn(user)
                .cache());
    }

    private Mono<Void> completeSignup(User user) {
        return identityClient.setClaims(user.id(), user.roles(), List.of())
                .then(Mono.defer(() -> userRepository.create(user)));
    }

    private Mono<Void> compensateSignup(String uid, Throwable error) {
        return identityClient.deleteUser(uid)
                .onErrorResume(cleanupError -> {
                    log.atError().setMessage("Signup compensation failed, Firebase account left behind")
                            .addKeyValue(USER_ID, uid)
                            .addKeyValue("error", cleanupError.toString())
                            .log();
                    return Mono.empty();
                })
                .then(Mono.error(error));
    }

    private Mono<User> existingUser(String userId) {
        return userRepository.findById(userId)
                .switchIfEmpty(Mono.error(() -> new UserNotFoundException(userId)));
    }

    private static Mono<User> active(User user) {
        return user.isActive() ? Mono.just(user) : Mono.error(new AccountDisabledException());
    }

    private Mono<User> emailVerified(User user) {
        return identityClient.status(user.id())
                .flatMap(status -> status.emailVerified() ? Mono.just(user)
                        : Mono.error(new EmailNotVerifiedException()));
    }

    private Mono<SessionResponse> session(User user, boolean signIn) {
        return permissionResolver.load().flatMap(permissions -> claimsPushed(user, permissions)
                .flatMap(claimsChanged -> loginRecorded(user, signIn)
                        .map(recorded -> new SessionResponse(
                                UserMapper.toAuthUser(recorded, permissions.effective(recorded.roles())),
                                claimsChanged))));
    }

    private Mono<Boolean> claimsPushed(User user, RolePermissions permissions) {
        if (!user.claimsStale()) {
            return Mono.just(false);
        }
        return claimsSynchronizer.push(user, permissions);
    }

    private Mono<User> loginRecorded(User user, boolean signIn) {
        if (!signIn) {
            return Mono.just(user);
        }
        User loggedIn = user.withLastLogin(clock.instant());
        return userRepository.recordLogin(user.id(), loggedIn.lastLoginAt()).thenReturn(loggedIn);
    }

    private record ResolvedAccount(User user, boolean created) {
    }
}
