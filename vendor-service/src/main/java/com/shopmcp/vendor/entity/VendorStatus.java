package com.shopmcp.vendor.entity;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

public enum VendorStatus {

    PENDING,
    APPROVED,
    REJECTED,
    SUSPENDED;

    private static final Map<VendorStatus, Set<VendorStatus>> ALLOWED = Map.of(
            PENDING, EnumSet.of(APPROVED, REJECTED),
            APPROVED, EnumSet.of(SUSPENDED),
            SUSPENDED, EnumSet.of(APPROVED),
            REJECTED, EnumSet.of(PENDING));

    public boolean canTransitionTo(VendorStatus target) {
        return ALLOWED.getOrDefault(this, Set.of()).contains(target);
    }
}
