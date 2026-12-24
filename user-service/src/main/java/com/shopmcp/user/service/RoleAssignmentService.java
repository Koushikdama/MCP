package com.shopmcp.user.service;

import com.shopmcp.user.dto.request.ChangeRoleRequest;
import com.shopmcp.user.dto.request.UpdateUserRoleRequest;
import com.shopmcp.user.dto.response.ManagedUserDetailResponse;
import com.shopmcp.user.dto.response.UserSummaryResponse;
import com.shopmcp.user.entity.RoleAction;
import com.shopmcp.user.entity.RoleAuditAction;
import com.shopmcp.user.entity.RoleChangeSource;
import com.shopmcp.user.entity.SystemRoles;
import com.shopmcp.user.entity.User;
import com.shopmcp.user.exception.CannotModifySelfException;
import com.shopmcp.user.exception.LastAdminException;
import com.shopmcp.user.exception.RoleNotAssignableException;
import com.shopmcp.user.exception.RoleNotFoundException;
import com.shopmcp.user.exception.UserNotFoundException;
import com.shopmcp.user.mapper.UserMapper;
import com.shopmcp.user.repository.RoleAuditRepository;
import com.shopmcp.user.repository.RoleRepository;
import com.shopmcp.user.repository.TransactionRunner;
import com.shopmcp.user.repository.Tx;
import com.shopmcp.user.repository.UserRepository;
import com.shopmcp.user.security.CurrentUser;
import com.shopmcp.user.security.SystemRole;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class RoleAssignmentService {

    private static final Logger log = LoggerFactory.getLogger(RoleAssignmentService.class);
    private static final int MIN_ACTIVE_ADMINS_AFTER_CHANGE = 1;

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final RoleAuditRepository roleAuditRepository;
    private final TransactionRunner transactionRunner;
    private final ClaimsSynchronizer claimsSynchronizer;
    private final UserManagementService userManagementService;
    private final Clock clock;

    public RoleAssignmentService(UserRepository userRepository, RoleRepository roleRepository,
                                 RoleAuditRepository roleAuditRepository, TransactionRunner transactionRunner,
                                 ClaimsSynchronizer claimsSynchronizer, UserManagementService userManagementService,
                                 Clock clock) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.roleAuditRepository = roleAuditRepository;
        this.transactionRunner = transactionRunner;
        this.claimsSynchronizer = claimsSynchronizer;
        this.userManagementService = userManagementService;
        this.clock = clock;
    }

    public Mono<ManagedUserDetailResponse> changeUserRole(CurrentUser actor, String userId,
                                                          UpdateUserRoleRequest request) {
        String role = RoleNames.normalize(request.role());
        if (SystemRole.USER.name().equals(role) || SystemRole.VENDOR.name().equals(role)) {
            return Mono.error(new RoleNotAssignableException(role));
        }
        boolean adminRole = SystemRole.ADMIN.name().equals(role);
        if (adminRole && request.action() == RoleAction.REVOKE && userId.equals(actor.userId())) {
            return Mono.error(new CannotModifySelfException("You cannot revoke your own ADMIN role."));
        }
        return transactionRunner.run(tx -> loadUser(tx, userId)
                        .flatMap(user -> roleRepository.findByName(tx, role)
                                .switchIfEmpty(Mono.error(() -> new RoleNotFoundException(role)))
                                .flatMap(found -> apply(tx, user, role, request.action(), actor.userId(),
                                        RoleChangeSource.ADMIN_API))))
                .flatMap(change -> afterChange(change, role, request.action(), actor.userId(), change.changed()))
                .flatMap(userManagementService::toDetail);
    }

    public Mono<UserSummaryResponse> changeVendorRole(String actorId, String userId, ChangeRoleRequest request) {
        String role = RoleNames.normalize(request.role());
        if (!SystemRole.VENDOR.name().equals(role)) {
            return Mono.error(new RoleNotAssignableException(role));
        }
        String actor = actorId == null || actorId.isBlank() ? SystemRoles.SYSTEM_ACTOR : actorId;
        return transactionRunner.run(tx -> loadUser(tx, userId)
                        .flatMap(user -> apply(tx, user, role, request.action(), actor,
                                RoleChangeSource.INTERNAL_API)))
                .flatMap(change -> afterChange(change, role, request.action(), actor, true))
                .map(UserMapper::toSummary);
    }

    private Mono<User> loadUser(Tx tx, String userId) {
        return userRepository.findById(tx, userId).switchIfEmpty(Mono.error(() -> new UserNotFoundException(userId)));
    }

    private Mono<RoleChange> apply(Tx tx, User user, String role, RoleAction action, String actorId,
                                   RoleChangeSource source) {
        if (action == RoleAction.GRANT) {
            if (user.holdsRole(role)) {
                return Mono.just(new RoleChange(user, false));
            }
            return Mono.just(write(tx, user.withRoles(RoleNames.with(user.roles(), role)), role,
                    RoleAuditAction.ROLE_GRANTED, actorId, source));
        }
        if (!user.holdsRole(role)) {
            return Mono.just(new RoleChange(user, false));
        }
        Mono<Boolean> allowed = SystemRole.ADMIN.name().equals(role) && user.isActive()
                ? userRepository.countActiveAdmins(tx).map(count -> count > MIN_ACTIVE_ADMINS_AFTER_CHANGE)
                : Mono.just(true);
        return allowed.flatMap(ok -> ok
                ? Mono.just(write(tx, user.withRoles(RoleNames.without(user.roles(), role)), role,
                RoleAuditAction.ROLE_REVOKED, actorId, source))
                : Mono.error(new LastAdminException()));
    }

    private RoleChange write(Tx tx, User updated, String role, RoleAuditAction action, String actorId,
                             RoleChangeSource source) {
        userRepository.save(tx, updated);
        roleAuditRepository.append(tx, RoleAuditEvents.assignment(actorId, action, role, updated.id(), source,
                clock.instant()));
        return new RoleChange(updated, true);
    }

    private Mono<User> afterChange(RoleChange change, String role, RoleAction action, String actorId,
                                   boolean syncClaims) {
        log.atInfo().setMessage("Role changed")
                .addKeyValue("actorId", actorId)
                .addKeyValue("userId", change.user().id())
                .addKeyValue("role", role)
                .addKeyValue("action", action)
                .addKeyValue("changed", change.changed())
                .log();
        Mono<Void> sync = syncClaims ? claimsSynchronizer.sync(change.user().id()) : Mono.empty();
        return sync.thenReturn(change.user());
    }

    private record RoleChange(User user, boolean changed) {
    }
}
