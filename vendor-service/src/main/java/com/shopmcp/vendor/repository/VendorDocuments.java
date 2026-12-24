package com.shopmcp.vendor.repository;

import com.google.cloud.firestore.DocumentSnapshot;
import com.shopmcp.vendor.entity.PickupAddress;
import com.shopmcp.vendor.entity.StoreProfile;
import com.shopmcp.vendor.entity.StoreRating;
import com.shopmcp.vendor.entity.Vendor;
import com.shopmcp.vendor.entity.VendorStatus;
import com.shopmcp.vendor.entity.VendorStatusHistory;
import com.shopmcp.vendor.repository.support.FirestoreValues;
import com.shopmcp.vendor.util.SearchTokens;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

final class VendorDocuments {

    private VendorDocuments() {
    }

    static Map<String, Object> toDocument(Vendor vendor) {
        StoreProfile profile = vendor.profile();
        PickupAddress address = profile.pickupAddress();
        Map<String, Object> document = new HashMap<>();
        document.put(VendorFields.ID, vendor.id());
        document.put(VendorFields.USER_ID, vendor.userId());
        document.put(VendorFields.STORE_NAME, profile.storeName());
        document.put(VendorFields.STORE_NAME_KEY, profile.storeNameKey());
        document.put(VendorFields.SLUG, profile.slug());
        document.put(VendorFields.DESCRIPTION, profile.description());
        document.put(VendorFields.BUSINESS_EMAIL, profile.businessEmail());
        document.put(VendorFields.BUSINESS_PHONE, profile.businessPhone());
        document.put(VendorFields.GSTIN, vendor.gstin());
        document.put(VendorFields.PICKUP_LINE1, address.line1());
        document.put(VendorFields.PICKUP_LINE2, address.line2());
        document.put(VendorFields.PICKUP_CITY, address.city());
        document.put(VendorFields.PICKUP_STATE, address.state());
        document.put(VendorFields.PICKUP_POSTAL_CODE, address.postalCode());
        document.put(VendorFields.PICKUP_COUNTRY, address.country());
        document.put(VendorFields.STATUS, vendor.status().name());
        document.put(VendorFields.REJECTION_REASON, vendor.rejectionReason());
        document.put(VendorFields.SUSPENSION_REASON, vendor.suspensionReason());
        document.put(VendorFields.APPROVED_AT, FirestoreValues.timestamp(vendor.approvedAt()));
        document.put(VendorFields.APPROVED_BY, vendor.approvedBy());
        document.put(VendorFields.CREATED_AT, FirestoreValues.timestamp(vendor.createdAt()));
        document.put(VendorFields.UPDATED_AT, FirestoreValues.timestamp(vendor.updatedAt()));
        document.put(VendorFields.VERSION, vendor.version());
        document.putAll(ratingDocument(vendor.rating()));
        document.put(VendorFields.SEARCH_TOKENS, SearchTokens.tokenize(profile.storeName()));
        return document;
    }

    static Vendor fromSnapshot(DocumentSnapshot snapshot) {
        PickupAddress address = new PickupAddress(
                snapshot.getString(VendorFields.PICKUP_LINE1),
                snapshot.getString(VendorFields.PICKUP_LINE2),
                snapshot.getString(VendorFields.PICKUP_CITY),
                snapshot.getString(VendorFields.PICKUP_STATE),
                snapshot.getString(VendorFields.PICKUP_POSTAL_CODE),
                snapshot.getString(VendorFields.PICKUP_COUNTRY));
        StoreProfile profile = new StoreProfile(
                snapshot.getString(VendorFields.STORE_NAME),
                snapshot.getString(VendorFields.SLUG),
                snapshot.getString(VendorFields.DESCRIPTION),
                snapshot.getString(VendorFields.BUSINESS_EMAIL),
                snapshot.getString(VendorFields.BUSINESS_PHONE),
                address);
        return new Vendor(
                snapshot.getString(VendorFields.ID),
                snapshot.getString(VendorFields.USER_ID),
                profile,
                snapshot.getString(VendorFields.GSTIN),
                FirestoreValues.enumValue(snapshot, VendorFields.STATUS, VendorStatus.class),
                snapshot.getString(VendorFields.REJECTION_REASON),
                snapshot.getString(VendorFields.SUSPENSION_REASON),
                FirestoreValues.instant(snapshot, VendorFields.APPROVED_AT),
                snapshot.getString(VendorFields.APPROVED_BY),
                FirestoreValues.instant(snapshot, VendorFields.CREATED_AT),
                FirestoreValues.instant(snapshot, VendorFields.UPDATED_AT),
                FirestoreValues.longValue(snapshot, VendorFields.VERSION),
                rating(snapshot));
    }

    static Map<String, Object> ratingDocument(StoreRating rating) {
        return Map.of(VendorFields.RATING_AVERAGE, rating.average().doubleValue(),
                VendorFields.RATING_COUNT, (long) rating.count());
    }

    static StoreRating rating(DocumentSnapshot snapshot) {
        Double average = snapshot.getDouble(VendorFields.RATING_AVERAGE);
        return average == null
                ? StoreRating.NONE
                : new StoreRating(BigDecimal.valueOf(average),
                        FirestoreValues.integer(snapshot, VendorFields.RATING_COUNT));
    }

    static Map<String, Object> toDocument(VendorStatusHistory history) {
        Map<String, Object> document = new HashMap<>();
        document.put(VendorFields.ID, history.id());
        document.put(VendorFields.VENDOR_ID, history.vendorId());
        document.put(VendorFields.FROM_STATUS, history.fromStatus() == null ? null : history.fromStatus().name());
        document.put(VendorFields.TO_STATUS, history.toStatus().name());
        document.put(VendorFields.REASON, history.reason());
        document.put(VendorFields.CHANGED_BY, history.changedBy());
        document.put(VendorFields.CREATED_AT, FirestoreValues.timestamp(history.createdAt()));
        return document;
    }

    static VendorStatusHistory historyFromSnapshot(DocumentSnapshot snapshot) {
        return new VendorStatusHistory(
                snapshot.getString(VendorFields.ID),
                snapshot.getString(VendorFields.VENDOR_ID),
                FirestoreValues.enumValue(snapshot, VendorFields.FROM_STATUS, VendorStatus.class),
                FirestoreValues.enumValue(snapshot, VendorFields.TO_STATUS, VendorStatus.class),
                snapshot.getString(VendorFields.REASON),
                snapshot.getString(VendorFields.CHANGED_BY),
                FirestoreValues.instant(snapshot, VendorFields.CREATED_AT));
    }

    static Map<String, Object> guardDocument(String vendorId, Instant createdAt) {
        return Map.of(VendorFields.VENDOR_ID, vendorId,
                VendorFields.CREATED_AT, FirestoreValues.timestamp(createdAt));
    }

    static boolean isHeldByOther(DocumentSnapshot guard, String vendorId) {
        return guard.exists() && !vendorId.equals(guard.getString(VendorFields.VENDOR_ID));
    }
}
