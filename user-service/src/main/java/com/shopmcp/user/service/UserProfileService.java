package com.shopmcp.user.service;

import com.shopmcp.user.client.FirebaseIdentityClient;
import com.shopmcp.user.client.IdentityToolkitClient;
import com.shopmcp.user.dto.request.ChangePasswordRequest;
import com.shopmcp.user.dto.request.UpdateProfileRequest;
import com.shopmcp.user.dto.response.UserResponse;
import com.shopmcp.user.entity.User;
import com.shopmcp.user.exception.CurrentPasswordIncorrectException;
import com.shopmcp.user.exception.InvalidCredentialsException;
import com.shopmcp.user.exception.UserNotFoundException;
import com.shopmcp.user.mapper.UserMapper;
import com.shopmcp.user.repository.TransactionRunner;
import com.shopmcp.user.repository.UserRepository;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class UserProfileService {

    private static final Logger log = LoggerFactory.getLogger(UserProfileService.class);

    private final UserRepository userRepository;
    private final TransactionRunner transactionRunner;
    private final PermissionResolver permissionResolver;
    private final FirebaseIdentityClient identityClient;
    private final IdentityToolkitClient identityToolkitClient;
    private final PasswordPolicy passwordPolicy;
    private final Clock clock;

    public UserProfileService(UserRepository userRepository, TransactionRunner transactionRunner,
                              PermissionResolver permissionResolver, FirebaseIdentityClient identityClient,
                              IdentityToolkitClient identityToolkitClient, PasswordPolicy passwordPolicy,
                              Clock clock) {
        this.userRepository = userRepository;
        this.transactionRunner = transactionRunner;
        this.permissionResolver = permissionResolver;
        this.identityClient = identityClient;
        this.identityToolkitClient = identityToolkitClient;
        this.passwordPolicy = passwordPolicy;
        this.clock = clock;
    }

    public Mono<UserResponse> me(String userId) {
        return userRepository.findById(userId)
                .switchIfEmpty(Mono.error(() -> new UserNotFoundException(userId)))
                .flatMap(this::toResponse);
    }

    public Mono<UserResponse> updateProfile(String userId, UpdateProfileRequest request) {
        return transactionRunner.run(tx -> userRepository.findById(tx, userId)
                        .switchIfEmpty(Mono.error(() -> new UserNotFoundException(userId)))
                        .map(user -> {
                            User updated = user.withProfile(request.firstName().trim(),
                                    Texts.trimToNull(request.lastName()), request.phone(), clock.instant());
                            userRepository.save(tx, updated);
                            return updated;
                        }))
                .flatMap(updated -> identityClient.updateDisplayName(updated.id(), updated.displayName())
                        .thenReturn(updated))
                .flatMap(this::toResponse);
    }

    public Mono<Void> changePassword(String userId, ChangePasswordRequest request) {
        return userRepository.findById(userId)
                .switchIfEmpty(Mono.error(() -> new UserNotFoundException(userId)))
                .flatMap(user -> identityToolkitClient.signInWithPassword(user.email(), request.currentPassword())
                        .onErrorMap(InvalidCredentialsException.class, wrong -> new CurrentPasswordIncorrectException())
                        .then(passwordPolicy.checkChange(request.newPassword(), request.currentPassword(),
                                user.email()))
                        .then(identityClient.updatePassword(user.id(), request.newPassword()))
                        .then(identityClient.revokeRefreshTokens(user.id())))
                .doOnSuccess(done -> log.atInfo().setMessage("Password changed").addKeyValue("userId", userId).log());
    }

    private Mono<UserResponse> toResponse(User user) {
        return permissionResolver.load()
                .map(permissions -> UserMapper.toUserResponse(user, permissions.effective(user.roles())));
    }
}
