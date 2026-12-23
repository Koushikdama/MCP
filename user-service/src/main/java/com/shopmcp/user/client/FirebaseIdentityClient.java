package com.shopmcp.user.client;

import com.google.api.core.ApiFuture;
import com.google.firebase.ErrorCode;
import com.google.firebase.auth.AuthErrorCode;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseAuthException;
import com.google.firebase.auth.UserRecord;
import com.shopmcp.user.client.dto.IdentityStatus;
import com.shopmcp.user.client.dto.NewIdentity;
import com.shopmcp.user.client.dto.SessionValidity;
import com.shopmcp.user.exception.DownstreamUnavailableException;
import com.shopmcp.user.exception.EmailAlreadyExistsException;
import com.shopmcp.user.exception.IdentityProviderException;
import com.shopmcp.user.exception.UserNotFoundException;
import com.shopmcp.user.repository.support.FirestoreReactive;
import com.shopmcp.user.security.ShopClaims;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

@Component
public class FirebaseIdentityClient {

    private static final long MILLIS_PER_SECOND = 1_000;
    private static final Set<ErrorCode> TRANSIENT_CODES = Set.of(ErrorCode.UNAVAILABLE, ErrorCode.DEADLINE_EXCEEDED,
            ErrorCode.INTERNAL, ErrorCode.UNKNOWN);

    private final FirebaseAuth firebaseAuth;

    public FirebaseIdentityClient(FirebaseAuth firebaseAuth) {
        this.firebaseAuth = firebaseAuth;
    }

    public Mono<String> createUser(NewIdentity identity) {
        UserRecord.CreateRequest request = new UserRecord.CreateRequest()
                .setUid(identity.uid())
                .setEmail(identity.email())
                .setEmailVerified(identity.emailVerified())
                .setDisplayName(identity.displayName());
        if (identity.hasPassword()) {
            request.setPassword(identity.password());
        }
        return call(identity.uid(), () -> firebaseAuth.createUserAsync(request)).map(UserRecord::getUid);
    }

    public Mono<IdentityStatus> findByEmail(String email) {
        return call(email, () -> firebaseAuth.getUserByEmailAsync(email))
                .map(FirebaseIdentityClient::toStatus)
                .onErrorResume(UserNotFoundException.class, notFound -> Mono.empty());
    }

    public Mono<IdentityStatus> status(String uid) {
        return call(uid, () -> firebaseAuth.getUserAsync(uid)).map(FirebaseIdentityClient::toStatus);
    }

    public Mono<SessionValidity> sessionValidity(String uid) {
        return call(uid, () -> firebaseAuth.getUserAsync(uid))
                .map(user -> new SessionValidity(user.getTokensValidAfterTimestamp() / MILLIS_PER_SECOND,
                        user.isDisabled()));
    }

    public Mono<Void> markEmailVerified(String uid) {
        return call(uid, () -> firebaseAuth.updateUserAsync(new UserRecord.UpdateRequest(uid).setEmailVerified(true)))
                .then();
    }

    public Mono<Void> verifyEmailAndReplacePassword(String uid, String password) {
        return call(uid, () -> firebaseAuth.updateUserAsync(new UserRecord.UpdateRequest(uid)
                .setEmailVerified(true)
                .setPassword(password))).then();
    }

    public Mono<String> createCustomToken(String uid) {
        return call(uid, () -> firebaseAuth.createCustomTokenAsync(uid));
    }

    public Mono<Void> deleteUser(String uid) {
        return call(uid, () -> firebaseAuth.deleteUserAsync(uid));
    }

    public Mono<Void> setClaims(String uid, List<String> roles, List<String> permissions) {
        Map<String, Object> claims = Map.of(ShopClaims.ROLES, List.copyOf(roles),
                ShopClaims.PERMISSIONS, List.copyOf(permissions));
        return call(uid, () -> firebaseAuth.setCustomUserClaimsAsync(uid, claims));
    }

    public Mono<Void> updatePassword(String uid, String password) {
        return call(uid, () -> firebaseAuth.updateUserAsync(new UserRecord.UpdateRequest(uid).setPassword(password)))
                .then();
    }

    public Mono<Void> updateDisplayName(String uid, String displayName) {
        return call(uid, () -> firebaseAuth.updateUserAsync(new UserRecord.UpdateRequest(uid)
                .setDisplayName(displayName))).then();
    }

    public Mono<Void> setDisabled(String uid, boolean disabled) {
        return call(uid, () -> firebaseAuth.updateUserAsync(new UserRecord.UpdateRequest(uid).setDisabled(disabled)))
                .then();
    }

    public Mono<Void> revokeRefreshTokens(String uid) {
        return call(uid, () -> firebaseAuth.revokeRefreshTokensAsync(uid));
    }

    private static IdentityStatus toStatus(UserRecord user) {
        return new IdentityStatus(user.getUid(), user.isEmailVerified());
    }

    private static <T> Mono<T> call(String subject, Supplier<ApiFuture<T>> operation) {
        return FirestoreReactive.mono(operation)
                .onErrorMap(FirebaseAuthException.class, error -> translate(subject, error));
    }

    static RuntimeException translate(String subject, FirebaseAuthException error) {
        if (error.getAuthErrorCode() == AuthErrorCode.EMAIL_ALREADY_EXISTS) {
            return new EmailAlreadyExistsException();
        }
        if (error.getAuthErrorCode() == AuthErrorCode.USER_NOT_FOUND) {
            return new UserNotFoundException(subject);
        }
        if (TRANSIENT_CODES.contains(error.getErrorCode())) {
            return new DownstreamUnavailableException(IdentityToolkitClient.SERVICE_NAME, error);
        }
        return new IdentityProviderException("The identity provider rejected the request.", error);
    }
}
