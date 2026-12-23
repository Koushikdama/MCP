package com.shopmcp.vendor.mapper;

import com.shopmcp.vendor.dto.request.ApplyVendorRequest;
import com.shopmcp.vendor.dto.request.PickupAddressRequest;
import com.shopmcp.vendor.dto.request.UpdateVendorProfileRequest;
import com.shopmcp.vendor.dto.response.PickupAddressResponse;
import com.shopmcp.vendor.dto.response.VendorDetailResponse;
import com.shopmcp.vendor.dto.response.VendorResponse;
import com.shopmcp.vendor.dto.response.VendorStatusHistoryResponse;
import com.shopmcp.vendor.dto.response.VendorSummaryResponse;
import com.shopmcp.vendor.entity.PickupAddress;
import com.shopmcp.vendor.entity.StoreProfile;
import com.shopmcp.vendor.entity.Vendor;
import com.shopmcp.vendor.entity.VendorStatusHistory;
import java.math.BigDecimal;
import java.util.List;

public final class VendorMapper {

    public static final BigDecimal RATING_AVERAGE_PLACEHOLDER = BigDecimal.valueOf(0, 1);
    public static final int RATING_COUNT_PLACEHOLDER = 0;

    private VendorMapper() {
    }

    public static VendorDetailResponse toPublic(Vendor vendor) {
        StoreProfile profile = vendor.profile();
        return new VendorDetailResponse(vendor.id(), profile.storeName(), profile.slug(), profile.description(),
                profile.pickupAddress().city(), profile.pickupAddress().state(), RATING_AVERAGE_PLACEHOLDER,
                RATING_COUNT_PLACEHOLDER, vendor.approvedAt(), null, null, null, null, null, null, null, null, null,
                null, null, null, null);
    }

    public static VendorResponse toOwner(Vendor vendor) {
        StoreProfile profile = vendor.profile();
        return new VendorResponse(vendor.id(), vendor.userId(), profile.storeName(), profile.slug(),
                profile.description(), profile.businessEmail(), profile.businessPhone(), vendor.gstin(),
                toAddress(profile.pickupAddress()), vendor.status(), vendor.rejectionReason(),
                vendor.suspensionReason(), vendor.approvedAt(), vendor.createdAt(), vendor.updatedAt());
    }

    public static VendorDetailResponse toDetail(Vendor vendor, List<VendorStatusHistory> history) {
        StoreProfile profile = vendor.profile();
        List<VendorStatusHistoryResponse> statusHistory = history.isEmpty() ? null
                : history.stream().map(VendorMapper::toHistory).toList();
        return new VendorDetailResponse(vendor.id(), profile.storeName(), profile.slug(), profile.description(),
                profile.pickupAddress().city(), profile.pickupAddress().state(), RATING_AVERAGE_PLACEHOLDER,
                RATING_COUNT_PLACEHOLDER, vendor.approvedAt(), vendor.userId(), profile.businessEmail(),
                profile.businessPhone(), vendor.gstin(), toAddress(profile.pickupAddress()), vendor.status(),
                vendor.rejectionReason(), vendor.suspensionReason(), vendor.approvedAt(), vendor.approvedBy(),
                vendor.createdAt(), vendor.updatedAt(), statusHistory);
    }

    public static VendorSummaryResponse toSummary(Vendor vendor) {
        return new VendorSummaryResponse(vendor.id(), vendor.userId(), vendor.profile().storeName(), vendor.status());
    }

    public static StoreProfile toProfile(ApplyVendorRequest request, String slug) {
        return new StoreProfile(request.storeName(), slug, request.description(), request.businessEmail(),
                request.businessPhone(), toAddress(request.pickupAddress()));
    }

    public static StoreProfile toProfile(UpdateVendorProfileRequest request, String slug) {
        return new StoreProfile(request.storeName(), slug, request.description(), request.businessEmail(),
                request.businessPhone(), toAddress(request.pickupAddress()));
    }

    private static PickupAddress toAddress(PickupAddressRequest request) {
        return PickupAddress.inIndia(request.line1(), request.line2(), request.city(), request.state(),
                request.postalCode());
    }

    private static PickupAddressResponse toAddress(PickupAddress address) {
        return new PickupAddressResponse(address.line1(), address.line2(), address.city(), address.state(),
                address.postalCode(), address.country());
    }

    private static VendorStatusHistoryResponse toHistory(VendorStatusHistory history) {
        return new VendorStatusHistoryResponse(history.fromStatus(), history.toStatus(), history.reason(),
                history.changedBy(), history.createdAt());
    }
}
