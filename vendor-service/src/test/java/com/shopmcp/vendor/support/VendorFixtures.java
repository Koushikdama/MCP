package com.shopmcp.vendor.support;

import com.shopmcp.vendor.dto.request.ApplyVendorRequest;
import com.shopmcp.vendor.dto.request.PickupAddressRequest;
import com.shopmcp.vendor.dto.request.UpdateVendorProfileRequest;
import com.shopmcp.vendor.entity.PickupAddress;
import com.shopmcp.vendor.entity.StoreProfile;
import com.shopmcp.vendor.entity.Vendor;
import com.shopmcp.vendor.entity.VendorStatus;
import com.shopmcp.vendor.security.CurrentUser;
import com.shopmcp.vendor.security.SystemRole;
import java.time.Instant;
import java.util.Set;

public final class VendorFixtures {

    public static final Instant NOW = Instant.parse("2026-10-14T10:20:05.412Z");
    public static final String GSTIN = "29AAKCK4521M1ZQ";

    private VendorFixtures() {
    }

    public static CurrentUser currentUser(String userId) {
        return new CurrentUser(userId, userId + "@example.com", "Test User", Set.of(SystemRole.USER.name()), Set.of());
    }

    public static PickupAddressRequest addressRequest() {
        return new PickupAddressRequest("No. 18, Silk Weavers Colony", "Ashokapuram", "Mysuru", "Karnataka",
                "570008");
    }

    public static ApplyVendorRequest applyRequest(String storeName) {
        return new ApplyVendorRequest(storeName, "Handwoven Mysore silk sarees.", "Contact@KaveriHandlooms.in",
                "+919845012345", " 29aakck4521m1zq ", addressRequest());
    }

    public static UpdateVendorProfileRequest updateRequest(String storeName) {
        return new UpdateVendorProfileRequest(storeName, "Updated description", "sales@example.in",
                "+919876543210", addressRequest());
    }

    public static StoreProfile profile(String storeName, String slug) {
        return new StoreProfile(storeName, slug, "Handwoven Mysore silk sarees.", "contact@kaverihandlooms.in",
                "+919845012345", PickupAddress.inIndia("No. 18, Silk Weavers Colony", "Ashokapuram", "Mysuru",
                "Karnataka", "570008"));
    }

    public static Vendor vendor(String vendorId, String userId, String storeName, String slug, VendorStatus status) {
        Vendor pending = Vendor.newApplication(vendorId, userId, profile(storeName, slug), GSTIN, NOW);
        return switch (status) {
            case PENDING -> pending;
            case APPROVED -> pending.approve("admin-1", NOW);
            case REJECTED -> pending.reject("GSTIN does not match", NOW);
            case SUSPENDED -> pending.approve("admin-1", NOW).suspend("Counterfeit complaints", NOW);
        };
    }
}
