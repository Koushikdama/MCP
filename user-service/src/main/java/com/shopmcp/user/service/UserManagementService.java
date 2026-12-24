package com.shopmcp.user.service;

import com.shopmcp.user.client.FirebaseIdentityClient;
import com.shopmcp.user.dto.request.InternalUserSearchRequest;
import com.shopmcp.user.dto.request.UpdateUserStatusRequest;
import com.shopmcp.user.dto.request.UserSearchRequest;
import com.shopmcp.user.dto.response.ManagedUserDetailResponse;
import com.shopmcp.user.dto.response.ManagedUserSummaryResponse;
import com.shopmcp.user.dto.response.PageResponse;
import com.shopmcp.user.dto.response.UserCountsResponse;
import com.shopmcp.user.entity.User;
import com.shopmcp.user.entity.UserStatus;
import com.shopmcp.user.exception.AdminTargetForbiddenException;
import com.shopmcp.user.exception.CannotModifySelfException;
import com.shopmcp.user.exception.LastAdminException;
import com.shopmcp.user.exception.UserNotFoundException;
import com.shopmcp.user.exception.ValidationException;
import com.shopmcp.user.mapper.UserMapper;
import com.shopmcp.user.repository.TransactionRunner;
import com.shopmcp.user.repository.UserQuery;
import com.shopmcp.user.repository.UserRepository;
import com.shopmcp.user.security.CurrentUser;
import com.shopmcp.user.util.SearchTokens;
import com.shopmcp.user.web.PageQuery;
import com.shopmcp.user.web.SortQuery;
import java.time.Clock;
import java.time.Instant;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class UserManagementService {

    static final Set<String> SORT_FIELDS = Set.of("createdAt", "email", "firstName");
    static final SortQuery DEFAULT_SORT = new SortQuery("createdAt", true);
    private static final Logger log = LoggerFactory.getLogger(UserManagementService.class);
    private static final String SORT = "sort";
    private static final String CREATED_SORT_REQUIRED = "must sort by createdAt when a date range is set";
    private static final int MIN_ACTIVE_ADMINS_AFTER_CHANGE = 1;

    private final UserRepository userRepository;
    private final TransactionRunner transactionRunner;
    private final PermissionResolver permissionResolver;
    private final FirebaseIdentityClient identityClient;
    private final Clock clock;

    public UserManagementService(UserRepository userRepository, TransactionRunner transactionRunner,
                                 PermissionResolver permissionResolver, FirebaseIdentityClient identityClient,
                                 Clock clock) {
        this.userRepository = userRepository;
        this.transactionRunner = transactionRunner;
        this.permissionResolver = permissionResolver;
        this.identityClient = identityClient;
        this.clock = clock;
    }

    public Mono<PageResponse<ManagedUserSummaryResponse>> search(UserSearchRequest request) {
        return searchUsers(request.status(), request.role(), request.search(), request.sort(), request.page(),
                request.size());
    }

    public Mono<PageResponse<ManagedUserSummaryResponse>> searchUsers(UserStatus status, String role,
                                                                       String search, String sort, Integer page,
                                                                       Integer size) {
        return find(new InternalUserSearchRequest(search, role, status, null, null, page, size, sort));
    }

    public Mono<PageResponse<ManagedUserSummaryResponse>> find(InternalUserSearchRequest request) {
        return Mono.defer(() -> {
            PageQuery pageQuery = PageQuery.of(request.page(), request.size());
            SortQuery sortQuery = SortQuery.parse(request.sort(), SORT_FIELDS, DEFAULT_SORT);
            if (request.hasDateRange() && !DEFAULT_SORT.field().equals(sortQuery.field())) {
                throw new ValidationException(SORT, CREATED_SORT_REQUIRED, request.sort());
            }
            UserQuery query = new UserQuery(request.status(), request.role(),
                    SearchTokens.queryToken(request.search()).orElse(null), sortQuery.field(),
                    sortQuery.descending(), pageQuery.offset(), pageQuery.size(), request.createdFrom(),
                    request.createdTo());
            return Mono.zip(userRepository.search(query).collectList(), userRepository.count(query),
                            permissionResolver.load())
                    .map(result -> PageResponse.of(result.getT1().stream()
                            .map(user -> UserMapper.toManagedSummary(user, result.getT3().effective(user.roles())))
                            .toList(), pageQuery, result.getT2()));
        });
    }

    public Mono<UserCountsResponse> counts(Instant createdFrom, Instant createdTo) {
        return Mono.zip(userRepository.count(countQuery(UserStatus.ACTIVE, null, null)),
                        userRepository.count(countQuery(UserStatus.DISABLED, null, null)),
                        userRepository.count(countQuery(null, createdFrom, createdTo)))
                .map(counts -> new UserCountsResponse(counts.getT1() + counts.getT2(), counts.getT1(),
                        counts.getT2(), counts.getT3()));
    }

    public Mono<ManagedUserDetailResponse> detail(String userId) {
        return userRepository.findById(userId)
                .switchIfEmpty(Mono.error(() -> new UserNotFoundException(userId)))
                .flatMap(this::toDetail);
    }

    public Mono<ManagedUserDetailResponse> changeStatus(CurrentUser actor, String userId,
                                                        UpdateUserStatusRequest request) {
        if (userId.equals(actor.userId()) && request.status() == UserStatus.DISABLED) {
            return Mono.error(new CannotModifySelfException("You cannot disable your own account."));
        }
        return transactionRunner.run(tx -> userRepository.findById(tx, userId)
                        .switchIfEmpty(Mono.error(() -> new UserNotFoundException(userId)))
                        .flatMap(target -> {
                            if (target.isAdmin() && !actor.isAdmin()) {
                                return Mono.error(new AdminTargetForbiddenException());
                            }
                            if (target.status() == request.status()) {
                                return Mono.just(new StatusChange(target, false));
                            }
                            Mono<Boolean> allowed = request.status() == UserStatus.DISABLED && target.isAdmin()
                                    && target.isActive()
                                    ? userRepository.countActiveAdmins(tx)
                                    .map(count -> count > MIN_ACTIVE_ADMINS_AFTER_CHANGE)
                                    : Mono.just(true);
                            return allowed.flatMap(ok -> {
                                if (!ok) {
                                    return Mono.error(new LastAdminException());
                                }
                                User updated = target.withStatus(request.status(), clock.instant());
                                userRepository.save(tx, updated);
                                return Mono.just(new StatusChange(updated, true));
                            });
                        }))
                .flatMap(change -> applyToIdentity(change).thenReturn(change.user()))
                .doOnNext(user -> log.atInfo().setMessage("User status changed")
                        .addKeyValue("actorId", actor.userId())
                        .addKeyValue("targetUserId", userId)
                        .addKeyValue("status", request.status())
                        .addKeyValue("reason", request.reason())
                        .log())
                .flatMap(this::toDetail);
    }

    Mono<ManagedUserDetailResponse> toDetail(User user) {
        return permissionResolver.load()
                .map(permissions -> UserMapper.toManagedDetail(user, permissions.effective(user.roles())));
    }

    private static UserQuery countQuery(UserStatus status, Instant createdFrom, Instant createdTo) {
        return new UserQuery(status, null, null, DEFAULT_SORT.field(), DEFAULT_SORT.descending(), 0, 1, createdFrom,
                createdTo);
    }

    private Mono<Void> applyToIdentity(StatusChange change) {
        boolean disabled = change.user().status() == UserStatus.DISABLED;
        Mono<Void> revoke = disabled && change.changed()
                ? identityClient.revokeRefreshTokens(change.user().id())
                : Mono.empty();
        return identityClient.setDisabled(change.user().id(), disabled).then(revoke);
    }

    private record StatusChange(User user, boolean changed) {
    }
}
