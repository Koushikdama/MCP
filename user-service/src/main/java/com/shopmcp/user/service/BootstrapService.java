package com.shopmcp.user.service;

import com.shopmcp.user.client.FirebaseIdentityClient;
import com.shopmcp.user.client.dto.IdentityStatus;
import com.shopmcp.user.client.dto.NewIdentity;
import com.shopmcp.user.config.BootstrapAdminProperties;
import com.shopmcp.user.entity.Role;
import com.shopmcp.user.entity.RoleAuditAction;
import com.shopmcp.user.entity.RoleChangeSource;
import com.shopmcp.user.entity.SystemRoles;
import com.shopmcp.user.entity.User;
import com.shopmcp.user.repository.RoleAuditRepository;
import com.shopmcp.user.repository.RoleRepository;
import com.shopmcp.user.repository.TransactionRunner;
import com.shopmcp.user.repository.Tx;
import com.shopmcp.user.repository.UserRepository;
import com.shopmcp.user.security.SystemRole;
import com.shopmcp.user.util.Ids;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Service
public class BootstrapService {

    static final String ADMIN_FIRST_NAME = "Admin";
    private static final Logger log = LoggerFactory.getLogger(BootstrapService.class);

    private final BootstrapAdminProperties properties;
    private final RoleRepository roleRepository;
    private final UserRepository userRepository;
    private final RoleAuditRepository roleAuditRepository;
    private final TransactionRunner transactionRunner;
    private final FirebaseIdentityClient identityClient;
    private final ClaimsSynchronizer claimsSynchronizer;
    private final PasswordPolicy passwordPolicy;
    private final Clock clock;

    public BootstrapService(BootstrapAdminProperties properties, RoleRepository roleRepository,
                            UserRepository userRepository, RoleAuditRepository roleAuditRepository,
                            TransactionRunner transactionRunner, FirebaseIdentityClient identityClient,
                            ClaimsSynchronizer claimsSynchronizer, PasswordPolicy passwordPolicy, Clock clock) {
        this.properties = properties;
        this.roleRepository = roleRepository;
        this.userRepository = userRepository;
        this.roleAuditRepository = roleAuditRepository;
        this.transactionRunner = transactionRunner;
        this.identityClient = identityClient;
        this.claimsSynchronizer = claimsSynchronizer;
        this.passwordPolicy = passwordPolicy;
        this.clock = clock;
    }

    public Mono<Void> run() {
        return seedSystemRoles().then(bootstrapAdmin());
    }

    public Mono<Void> seedSystemRoles() {
        return Flux.fromArray(SystemRole.values())
                .concatMap(role -> transactionRunner.run(tx -> roleRepository.findById(tx, SystemRoles.id(role))
                        .hasElement()
                        .doOnNext(exists -> {
                            if (!exists) {
                                roleRepository.create(tx, systemRole(role, clock.instant()));
                            }
                        })))
                .then();
    }

    public Mono<Void> bootstrapAdmin() {
        if (!properties.isConfigured()) {
            return Mono.empty();
        }
        String email = Emails.normalize(properties.email());
        return userRepository.existsActiveAdmin().flatMap(exists -> {
            if (exists) {
                log.atInfo().setMessage("Active admin present, bootstrap skipped").log();
                return identityClient.findByEmail(email)
                        .filterWhen(identity -> userRepository.findById(identity.uid()).map(User::isAdmin)
                                .defaultIfEmpty(false))
                        .flatMap(this::verifiedUid)
                        .then();
            }
            return passwordPolicy.check(properties.password(), email)
                    .then(identityClient.findByEmail(email)
                            .flatMap(this::verifiedUid)
                            .switchIfEmpty(Mono.defer(() -> identityClient.createUser(NewIdentity.withPassword(
                                    Ids.newId(), email, properties.password(), ADMIN_FIRST_NAME, true)))))
                    .flatMap(uid -> transactionRunner.run(tx -> promote(tx, uid, email)).thenReturn(uid))
                    .flatMap(claimsSynchronizer::sync)
                    .doOnSuccess(done -> log.atInfo().setMessage("Bootstrap admin ready").log());
        });
    }

    private Mono<String> verifiedUid(IdentityStatus identity) {
        if (identity.emailVerified()) {
            return Mono.just(identity.uid());
        }
        return identityClient.markEmailVerified(identity.uid()).thenReturn(identity.uid());
    }

    private Mono<Boolean> promote(Tx tx, String uid, String email) {
        Instant now = clock.instant();
        return userRepository.findById(tx, uid)
                .map(existing -> {
                    if (existing.isAdmin()) {
                        return false;
                    }
                    userRepository.save(tx, existing.withRoles(RoleNames.with(existing.roles(),
                            SystemRole.ADMIN.name())));
                    auditGrant(tx, uid, now);
                    return true;
                })
                .switchIfEmpty(Mono.fromSupplier(() -> {
                    userRepository.create(tx, User.newUser(uid, email, ADMIN_FIRST_NAME, null, null,
                            List.of(SystemRole.USER.name(), SystemRole.ADMIN.name()), now));
                    auditGrant(tx, uid, now);
                    return true;
                }));
    }

    private void auditGrant(Tx tx, String uid, Instant now) {
        roleAuditRepository.append(tx, RoleAuditEvents.assignment(SystemRoles.SYSTEM_ACTOR,
                RoleAuditAction.ROLE_GRANTED, SystemRole.ADMIN.name(), uid, RoleChangeSource.BOOTSTRAP, now));
    }

    private static Role systemRole(SystemRole role, Instant now) {
        return new Role(SystemRoles.id(role), role.name(), SystemRoles.description(role), true, List.of(), null,
                now, now);
    }
}
