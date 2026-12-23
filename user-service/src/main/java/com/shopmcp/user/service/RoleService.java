package com.shopmcp.user.service;

import com.shopmcp.user.config.UserRulesProperties;
import com.shopmcp.user.dto.request.CreateRoleRequest;
import com.shopmcp.user.dto.request.RoleHolderSearchRequest;
import com.shopmcp.user.dto.request.RoleSearchRequest;
import com.shopmcp.user.dto.request.UpdateRoleRequest;
import com.shopmcp.user.dto.response.ManagedUserSummaryResponse;
import com.shopmcp.user.dto.response.PageResponse;
import com.shopmcp.user.dto.response.PermissionResponse;
import com.shopmcp.user.dto.response.RoleResponse;
import com.shopmcp.user.entity.Role;
import com.shopmcp.user.entity.RoleAuditAction;
import com.shopmcp.user.exception.CustomRoleLimitReachedException;
import com.shopmcp.user.exception.ReservedRoleNameException;
import com.shopmcp.user.exception.RoleAlreadyExistsException;
import com.shopmcp.user.exception.RoleInUseException;
import com.shopmcp.user.exception.RoleNotFoundException;
import com.shopmcp.user.exception.SystemRoleImmutableException;
import com.shopmcp.user.mapper.RoleMapper;
import com.shopmcp.user.repository.RoleAuditRepository;
import com.shopmcp.user.repository.RoleQuery;
import com.shopmcp.user.repository.RoleRepository;
import com.shopmcp.user.repository.TransactionRunner;
import com.shopmcp.user.repository.UserRepository;
import com.shopmcp.user.security.CurrentUser;
import com.shopmcp.user.security.Permission;
import com.shopmcp.user.security.SystemRole;
import com.shopmcp.user.util.Ids;
import com.shopmcp.user.util.SearchTokens;
import com.shopmcp.user.web.PageQuery;
import com.shopmcp.user.web.SortQuery;
import java.time.Clock;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Service
public class RoleService {

    static final Set<String> SORT_FIELDS = Set.of("name", "createdAt");
    static final SortQuery DEFAULT_SORT = new SortQuery("name", false);
    private static final Logger log = LoggerFactory.getLogger(RoleService.class);
    private static final String DESCRIPTION = "description";
    private static final String PERMISSIONS = "permissions";
    private static final String BEFORE = "before";
    private static final String AFTER = "after";

    private final RoleRepository roleRepository;
    private final UserRepository userRepository;
    private final RoleAuditRepository roleAuditRepository;
    private final TransactionRunner transactionRunner;
    private final PermissionSetValidator permissionSetValidator;
    private final ClaimsSynchronizer claimsSynchronizer;
    private final UserManagementService userManagementService;
    private final UserRulesProperties rules;
    private final Clock clock;

    public RoleService(RoleRepository roleRepository, UserRepository userRepository,
                       RoleAuditRepository roleAuditRepository, TransactionRunner transactionRunner,
                       PermissionSetValidator permissionSetValidator, ClaimsSynchronizer claimsSynchronizer,
                       UserManagementService userManagementService, UserRulesProperties rules, Clock clock) {
        this.roleRepository = roleRepository;
        this.userRepository = userRepository;
        this.roleAuditRepository = roleAuditRepository;
        this.transactionRunner = transactionRunner;
        this.permissionSetValidator = permissionSetValidator;
        this.claimsSynchronizer = claimsSynchronizer;
        this.userManagementService = userManagementService;
        this.rules = rules;
        this.clock = clock;
    }

    public Flux<PermissionResponse> catalog() {
        return Flux.fromIterable(Arrays.asList(Permission.values())).map(RoleMapper::toPermissionResponse);
    }

    public Mono<PageResponse<RoleResponse>> list(RoleSearchRequest request) {
        return Mono.defer(() -> {
            PageQuery pageQuery = PageQuery.of(request.page(), request.size());
            SortQuery sortQuery = SortQuery.parse(request.sort(), SORT_FIELDS, DEFAULT_SORT);
            RoleQuery query = new RoleQuery(request.type(), SearchTokens.queryToken(request.search()).orElse(null),
                    sortQuery.field(), sortQuery.descending(), pageQuery.offset(), pageQuery.size());
            Mono<List<RoleResponse>> content = roleRepository.search(query)
                    .flatMapSequential(this::toResponse)
                    .collectList();
            return Mono.zip(content, roleRepository.count(query))
                    .map(result -> PageResponse.of(result.getT1(), pageQuery, result.getT2()));
        });
    }

    public Mono<RoleResponse> get(String roleId) {
        return findRole(roleId).flatMap(this::toResponse);
    }

    public Mono<RoleResponse> create(CurrentUser actor, CreateRoleRequest request) {
        if (SystemRole.isReservedName(request.name())) {
            return Mono.error(new ReservedRoleNameException(request.name()));
        }
        return permissionSetValidator.validate(request.permissions())
                .flatMap(permissions -> transactionRunner.run(tx -> roleRepository.customRoleCount(tx)
                        .flatMap(count -> {
                            if (count >= rules.customRoleLimit()) {
                                return Mono.error(new CustomRoleLimitReachedException(rules.customRoleLimit()));
                            }
                            return roleRepository.existsByName(tx, request.name()).flatMap(exists -> {
                                if (exists) {
                                    return Mono.error(new RoleAlreadyExistsException(request.name()));
                                }
                                Role role = Role.newCustom(Ids.newId(), request.name(), request.description(),
                                        permissions, actor.userId(), clock.instant());
                                roleRepository.create(tx, role);
                                roleRepository.setCustomRoleCount(tx, count + 1);
                                roleAuditRepository.append(tx, RoleAuditEvents.definition(actor.userId(),
                                        RoleAuditAction.ROLE_CREATED, role.name(), definition(role),
                                        clock.instant()));
                                return Mono.just(role);
                            });
                        })))
                .doOnNext(role -> log.atInfo().setMessage("Role created")
                        .addKeyValue("adminId", actor.userId())
                        .addKeyValue("role", role.name())
                        .addKeyValue("permissions", role.permissions())
                        .log())
                .map(role -> RoleMapper.toResponse(role, 0));
    }

    public Mono<RoleResponse> update(CurrentUser actor, String roleId, UpdateRoleRequest request) {
        return permissionSetValidator.validate(request.permissions())
                .flatMap(permissions -> transactionRunner.run(tx -> roleRepository.findById(tx, roleId)
                        .switchIfEmpty(Mono.error(() -> new RoleNotFoundException(roleId)))
                        .flatMap(role -> {
                            if (role.system()) {
                                return Mono.error(new SystemRoleImmutableException(role.name()));
                            }
                            List<String> current = role.permissions().stream().sorted().toList();
                            if (Objects.equals(role.description(), request.description())
                                    && current.equals(permissions)) {
                                return Mono.just(new RoleUpdate(role, false));
                            }
                            Role updated = role.withDefinition(request.description(), permissions, clock.instant());
                            roleRepository.save(tx, updated);
                            roleAuditRepository.append(tx, RoleAuditEvents.definition(actor.userId(),
                                    RoleAuditAction.ROLE_UPDATED, role.name(),
                                    Map.of(BEFORE, definition(role), AFTER, definition(updated)), clock.instant()));
                            return Mono.just(new RoleUpdate(updated, !current.equals(permissions)));
                        })))
                .flatMap(update -> {
                    log.atInfo().setMessage("Role updated")
                            .addKeyValue("adminId", actor.userId())
                            .addKeyValue("role", update.role().name())
                            .addKeyValue("permissions", update.role().permissions())
                            .log();
                    Mono<Void> sync = update.permissionsChanged()
                            ? claimsSynchronizer.syncHolders(update.role().name())
                            : Mono.empty();
                    return sync.then(toResponse(update.role()));
                });
    }

    public Mono<Void> delete(CurrentUser actor, String roleId) {
        return transactionRunner.run(tx -> roleRepository.findById(tx, roleId)
                        .switchIfEmpty(Mono.error(() -> new RoleNotFoundException(roleId)))
                        .flatMap(role -> {
                            if (role.system()) {
                                return Mono.error(new SystemRoleImmutableException(role.name()));
                            }
                            return Mono.zip(userRepository.countByRole(tx, role.name()),
                                            roleRepository.customRoleCount(tx))
                                    .flatMap(counts -> {
                                        if (counts.getT1() > 0) {
                                            return Mono.error(new RoleInUseException(role.name(), counts.getT1()));
                                        }
                                        roleRepository.delete(tx, role);
                                        roleRepository.setCustomRoleCount(tx, Math.max(0, counts.getT2() - 1));
                                        roleAuditRepository.append(tx, RoleAuditEvents.definition(actor.userId(),
                                                RoleAuditAction.ROLE_DELETED, role.name(), definition(role),
                                                clock.instant()));
                                        return Mono.just(role);
                                    });
                        }))
                .doOnNext(role -> log.atInfo().setMessage("Role deleted")
                        .addKeyValue("adminId", actor.userId())
                        .addKeyValue("role", role.name())
                        .log())
                .then();
    }

    public Mono<PageResponse<ManagedUserSummaryResponse>> holders(String roleId, RoleHolderSearchRequest request) {
        return findRole(roleId).flatMap(role -> userManagementService.searchUsers(request.status(), role.name(),
                null, request.sort(), request.page(), request.size()));
    }

    private Mono<Role> findRole(String roleId) {
        return roleRepository.findById(roleId).switchIfEmpty(Mono.error(() -> new RoleNotFoundException(roleId)));
    }

    private Mono<RoleResponse> toResponse(Role role) {
        return userRepository.countByRole(role.name()).map(count -> RoleMapper.toResponse(role, count));
    }

    private static Map<String, Object> definition(Role role) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put(DESCRIPTION, role.description());
        details.put(PERMISSIONS, role.permissions().stream().sorted().toList());
        return details;
    }

    private record RoleUpdate(Role role, boolean permissionsChanged) {
    }
}
