package com.shopmcp.vendor.entity;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class VendorStatusTest {

    @Test
    void pendingCanBeApprovedOrRejected() {
        assertThat(allowedFrom(VendorStatus.PENDING)).containsExactlyInAnyOrder(VendorStatus.APPROVED,
                VendorStatus.REJECTED);
    }

    @Test
    void approvedCanOnlyBeSuspended() {
        assertThat(allowedFrom(VendorStatus.APPROVED)).containsExactly(VendorStatus.SUSPENDED);
    }

    @Test
    void suspendedCanOnlyBeReactivated() {
        assertThat(allowedFrom(VendorStatus.SUSPENDED)).containsExactly(VendorStatus.APPROVED);
    }

    @Test
    void rejectedCanOnlyReapply() {
        assertThat(allowedFrom(VendorStatus.REJECTED)).containsExactly(VendorStatus.PENDING);
    }

    @ParameterizedTest
    @EnumSource(VendorStatus.class)
    void noStatusTransitionsToItself(VendorStatus status) {
        assertThat(status.canTransitionTo(status)).isFalse();
    }

    private static Set<VendorStatus> allowedFrom(VendorStatus from) {
        Set<VendorStatus> allowed = EnumSet.noneOf(VendorStatus.class);
        for (VendorStatus target : VendorStatus.values()) {
            if (from.canTransitionTo(target)) {
                allowed.add(target);
            }
        }
        return allowed;
    }
}
