package com.shopmcp.vendor.repository;

import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Query;
import com.shopmcp.vendor.entity.VendorStatusHistory;
import com.shopmcp.vendor.repository.support.FirestoreReactive;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;

@Repository
public class VendorStatusHistoryRepository {

    private final Firestore firestore;

    public VendorStatusHistoryRepository(Firestore firestore) {
        this.firestore = firestore;
    }

    public Flux<VendorStatusHistory> findByVendorIdOrderByCreatedAtAsc(String vendorId) {
        Query query = firestore.collection(FirestoreCollections.VENDOR_STATUS_HISTORY)
                .whereEqualTo(VendorFields.VENDOR_ID, vendorId)
                .orderBy(VendorFields.CREATED_AT, Query.Direction.ASCENDING);
        return FirestoreReactive.documents(query).map(VendorDocuments::historyFromSnapshot);
    }
}
