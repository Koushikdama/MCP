package com.shopmcp.user.service;

import com.shopmcp.user.client.FirebaseIdentityClient;
import com.shopmcp.user.entity.User;
import com.shopmcp.user.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

@Component
public class ClaimsSynchronizer {

    private static final Logger log = LoggerFactory.getLogger(ClaimsSynchronizer.class);
    private static final int HOLDER_CONCURRENCY = 8;

    private final FirebaseIdentityClient identityClient;
    private final UserRepository userRepository;
    private final PermissionResolver permissionResolver;

    public ClaimsSynchronizer(FirebaseIdentityClient identityClient, UserRepository userRepository,
                              PermissionResolver permissionResolver) {
        this.identityClient = identityClient;
        this.userRepository = userRepository;
        this.permissionResolver = permissionResolver;
    }

    public Mono<Void> sync(String userId) {
        return userRepository.findById(userId)
                .flatMap(user -> permissionResolver.load().flatMap(permissions -> push(user, permissions)))
                .then();
    }

    public Mono<Void> syncHolders(String roleName) {
        return permissionResolver.load()
                .flatMapMany(permissions -> userRepository.findByRole(roleName)
                        .flatMap(user -> push(user, permissions), HOLDER_CONCURRENCY))
                .then();
    }

    public Mono<Boolean> push(User user, RolePermissions permissions) {
        return identityClient.setClaims(user.id(), user.roles(), permissions.claims(user.roles()))
                .thenReturn(true)
                .onErrorResume(error -> markStale(user, error))
                .flatMap(synced -> synced && user.claimsStale()
                        ? userRepository.markClaimsStale(user.id(), false).thenReturn(true)
                        : Mono.just(synced));
    }

    private Mono<Boolean> markStale(User user, Throwable error) {
        log.atWarn().setMessage("Custom claims update failed, marking claims stale")
                .addKeyValue("userId", user.id())
                .addKeyValue("error", error.toString())
                .log();
        return userRepository.markClaimsStale(user.id(), true).thenReturn(false);
    }
}
