package com.shopmcp.vendor.entity;

import java.time.Instant;

public record Vendor(String id, String userId, StoreProfile profile, String gstin, VendorStatus status,
                     String rejectionReason, String suspensionReason, Instant approvedAt, String approvedBy,
                     Instant createdAt, Instant updatedAt, long version, StoreRating rating) {

    public static final long INITIAL_VERSION = 0L;

    public static Vendor newApplication(String id, String userId, StoreProfile profile, String gstin, Instant now) {
        return new Vendor(id, userId, profile, gstin, VendorStatus.PENDING, null, null, null, null, now, now,
                INITIAL_VERSION, StoreRating.NONE);
    }

    public Vendor reapply(StoreProfile newProfile, String newGstin, Instant now) {
        return new Vendor(id, userId, newProfile, newGstin, VendorStatus.PENDING, null, suspensionReason,
                approvedAt, approvedBy, createdAt, now, version, rating);
    }

    public Vendor approve(String adminId, Instant now) {
        return new Vendor(id, userId, profile, gstin, VendorStatus.APPROVED, rejectionReason, suspensionReason,
                now, adminId, createdAt, now, version, rating);
    }

    public Vendor reject(String reason, Instant now) {
        return new Vendor(id, userId, profile, gstin, VendorStatus.REJECTED, reason, suspensionReason, approvedAt,
                approvedBy, createdAt, now, version, rating);
    }

    public Vendor suspend(String reason, Instant now) {
        return new Vendor(id, userId, profile, gstin, VendorStatus.SUSPENDED, rejectionReason, reason, approvedAt,
                approvedBy, createdAt, now, version, rating);
    }

    public Vendor reactivate(Instant now) {
        return new Vendor(id, userId, profile, gstin, VendorStatus.APPROVED, rejectionReason, null, approvedAt,
                approvedBy, createdAt, now, version, rating);
    }

    public Vendor withProfile(StoreProfile newProfile, Instant now) {
        return new Vendor(id, userId, newProfile, gstin, status, rejectionReason, suspensionReason, approvedAt,
                approvedBy, createdAt, now, version, rating);
    }

    public Vendor withVersion(long newVersion) {
        return new Vendor(id, userId, profile, gstin, status, rejectionReason, suspensionReason, approvedAt,
                approvedBy, createdAt, updatedAt, newVersion, rating);
    }

    public Vendor withRating(StoreRating newRating) {
        return new Vendor(id, userId, profile, gstin, status, rejectionReason, suspensionReason, approvedAt,
                approvedBy, createdAt, updatedAt, version, newRating);
    }

    public boolean isApproved() {
        return status == VendorStatus.APPROVED;
    }
}
