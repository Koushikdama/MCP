package com.shopmcp.user.entity;

import com.shopmcp.user.security.SystemRole;
import java.time.Instant;
import java.util.List;

public record User(String id, String email, String firstName, String lastName, String phone, UserStatus status,
                   List<String> roles, Instant lastLoginAt, boolean claimsStale, int addressCount,
                   Instant createdAt, Instant updatedAt) {

    public User {
        roles = List.copyOf(roles);
    }

    public static User newUser(String id, String email, String firstName, String lastName, String phone,
                               List<String> roles, Instant now) {
        return new User(id, email, firstName, lastName, phone, UserStatus.ACTIVE, roles, null, false, 0, now, now);
    }

    public boolean isActive() {
        return status == UserStatus.ACTIVE;
    }

    public boolean holdsRole(String role) {
        return roles.contains(role);
    }

    public boolean isAdmin() {
        return holdsRole(SystemRole.ADMIN.name());
    }

    public String displayName() {
        return lastName == null ? firstName : firstName + " " + lastName;
    }

    public User withProfile(String newFirstName, String newLastName, String newPhone, Instant now) {
        return new User(id, email, newFirstName, newLastName, newPhone, status, roles, lastLoginAt, claimsStale,
                addressCount, createdAt, now);
    }

    public User withStatus(UserStatus newStatus, Instant now) {
        return new User(id, email, firstName, lastName, phone, newStatus, roles, lastLoginAt, claimsStale,
                addressCount, createdAt, now);
    }

    public User withRoles(List<String> newRoles) {
        return new User(id, email, firstName, lastName, phone, status, newRoles, lastLoginAt, claimsStale,
                addressCount, createdAt, updatedAt);
    }

    public User withLastLogin(Instant at) {
        return new User(id, email, firstName, lastName, phone, status, roles, at, claimsStale, addressCount,
                createdAt, updatedAt);
    }

    public User withAddressCount(int newAddressCount) {
        return new User(id, email, firstName, lastName, phone, status, roles, lastLoginAt, claimsStale,
                newAddressCount, createdAt, updatedAt);
    }
}
