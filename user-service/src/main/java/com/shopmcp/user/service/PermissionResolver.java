package com.shopmcp.user.service;

import com.shopmcp.user.entity.Role;
import com.shopmcp.user.repository.RoleRepository;
import java.util.Set;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

@Component
public class PermissionResolver {

    private final RoleRepository roleRepository;

    public PermissionResolver(RoleRepository roleRepository) {
        this.roleRepository = roleRepository;
    }

    public Mono<RolePermissions> load() {
        return roleRepository.findAll()
                .filter(role -> !role.system())
                .collectMap(Role::name, role -> Set.copyOf(role.permissions()))
                .map(RolePermissions::new);
    }
}
