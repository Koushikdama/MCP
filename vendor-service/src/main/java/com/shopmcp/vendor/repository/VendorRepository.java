package com.shopmcp.vendor.repository;

import com.google.api.gax.rpc.ApiException;
import com.google.api.gax.rpc.StatusCode;
import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.FirestoreException;
import com.google.cloud.firestore.Query;
import com.google.cloud.firestore.Transaction;
import com.shopmcp.vendor.entity.StoreRating;
import com.shopmcp.vendor.entity.Vendor;
import com.shopmcp.vendor.entity.VendorStatusHistory;
import com.shopmcp.vendor.exception.DuplicateVendorKeyException;
import com.shopmcp.vendor.exception.UniqueVendorKey;
import com.shopmcp.vendor.exception.VendorVersionConflictException;
import com.shopmcp.vendor.repository.support.FirestoreReactive;
import com.shopmcp.vendor.repository.support.FirestoreValues;
import com.shopmcp.vendor.web.PageQuery;
import io.grpc.Status;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.IntStream;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public class VendorRepository {

    private static final int SINGLE_RESULT = 1;
    private static final int CURRENT_SNAPSHOT_INDEX = 0;
    private static final int FIRST_GUARD_INDEX = 1;

    private final Firestore firestore;

    public VendorRepository(Firestore firestore) {
        this.firestore = firestore;
    }

    public Mono<Vendor> findById(String vendorId) {
        return FirestoreReactive.existing(() -> vendors().document(vendorId).get())
                .map(VendorDocuments::fromSnapshot);
    }

    public Mono<Vendor> findByUserId(String userId) {
        Query query = vendors().whereEqualTo(VendorFields.USER_ID, userId).limit(SINGLE_RESULT);
        return FirestoreReactive.documents(query)
                .next()
                .map(VendorDocuments::fromSnapshot);
    }

    public Flux<Vendor> findAllById(Collection<String> vendorIds) {
        if (vendorIds.isEmpty()) {
            return Flux.empty();
        }
        DocumentReference[] references = vendorIds.stream()
                .map(vendors()::document)
                .toArray(DocumentReference[]::new);
        return FirestoreReactive.mono(() -> firestore.getAll(references))
                .flatMapIterable(snapshots -> snapshots)
                .filter(DocumentSnapshot::exists)
                .map(VendorDocuments::fromSnapshot);
    }

    public Flux<Vendor> search(VendorSearch search, PageQuery pageQuery) {
        Query query = filtered(search)
                .orderBy(search.sortField().fieldPath(),
                        search.descending() ? Query.Direction.DESCENDING : Query.Direction.ASCENDING)
                .offset(pageQuery.offset())
                .limit(pageQuery.size());
        return FirestoreReactive.documents(query).map(VendorDocuments::fromSnapshot);
    }

    public Mono<Long> count(VendorSearch search) {
        return FirestoreReactive.count(filtered(search));
    }

    public Mono<Vendor> insert(Vendor vendor, List<VendorStatusHistory> history) {
        DocumentReference vendorReference = vendors().document(vendor.id());
        List<Guard> guards = allGuards(vendor);
        return FirestoreReactive.transaction(firestore, transaction ->
                        FirestoreReactive.mono(() -> transaction.getAll(references(guards)))
                                .flatMap(snapshots -> firstHeldByOther(guards, snapshots, vendor.id())
                                        .<Mono<Vendor>>map(key -> Mono.error(new DuplicateVendorKeyException(key)))
                                        .orElseGet(() -> Mono.fromSupplier(() -> {
                                            transaction.create(vendorReference, VendorDocuments.toDocument(vendor));
                                            guards.forEach(guard -> transaction.create(guard.reference(),
                                                    VendorDocuments.guardDocument(vendor.id(), vendor.updatedAt())));
                                            history.forEach(entry -> appendHistory(transaction, entry));
                                            return vendor;
                                        }))))
                .onErrorMap(VendorRepository::isAlreadyExists, VendorVersionConflictException::new);
    }

    public Mono<Vendor> update(Vendor vendor) {
        return save(vendor, List.of());
    }

    public Mono<Vendor> update(Vendor vendor, VendorStatusHistory history) {
        return save(vendor, List.of(history));
    }

    public Mono<Boolean> updateRating(String vendorId, StoreRating rating) {
        DocumentReference reference = vendors().document(vendorId);
        return FirestoreReactive.transaction(firestore, transaction ->
                FirestoreReactive.mono(() -> transaction.get(reference))
                        .map(snapshot -> {
                            if (snapshot.exists()) {
                                transaction.update(reference, VendorDocuments.ratingDocument(rating));
                            }
                            return snapshot.exists();
                        }));
    }

    private Mono<Vendor> save(Vendor vendor, List<VendorStatusHistory> history) {
        DocumentReference vendorReference = vendors().document(vendor.id());
        List<Guard> guards = profileGuards(vendor);
        List<DocumentReference> reads = new ArrayList<>();
        reads.add(vendorReference);
        reads.addAll(List.of(references(guards)));
        return FirestoreReactive.transaction(firestore, transaction ->
                FirestoreReactive.mono(() -> transaction.getAll(reads.toArray(DocumentReference[]::new)))
                        .flatMap(snapshots -> {
                            DocumentSnapshot current = snapshots.get(CURRENT_SNAPSHOT_INDEX);
                            if (!current.exists()
                                    || FirestoreValues.longValue(current, VendorFields.VERSION) != vendor.version()) {
                                return Mono.error(new VendorVersionConflictException());
                            }
                            Vendor saved = vendor.withVersion(vendor.version() + 1)
                                    .withRating(VendorDocuments.rating(current));
                            List<DocumentSnapshot> guardSnapshots = snapshots.subList(FIRST_GUARD_INDEX,
                                    snapshots.size());
                            return firstHeldByOther(guards, guardSnapshots, vendor.id())
                                    .<Mono<Vendor>>map(key -> Mono.error(new DuplicateVendorKeyException(key)))
                                    .orElseGet(() -> Mono.fromSupplier(() -> {
                                        transaction.set(vendorReference, VendorDocuments.toDocument(saved));
                                        releaseStaleGuards(transaction, current, vendor);
                                        claimMissingGuards(transaction, guards, guardSnapshots, vendor);
                                        history.forEach(entry -> appendHistory(transaction, entry));
                                        return saved;
                                    }));
                        }))
                .onErrorMap(VendorRepository::isAlreadyExists, VendorVersionConflictException::new);
    }

    private void releaseStaleGuards(Transaction transaction, DocumentSnapshot current, Vendor vendor) {
        String previousKey = current.getString(VendorFields.STORE_NAME_KEY);
        String previousSlug = current.getString(VendorFields.SLUG);
        if (previousKey != null && !previousKey.equals(vendor.profile().storeNameKey())) {
            transaction.delete(storeNameGuard(previousKey));
        }
        if (previousSlug != null && !previousSlug.equals(vendor.profile().slug())) {
            transaction.delete(slugGuard(previousSlug));
        }
    }

    private void claimMissingGuards(Transaction transaction, List<Guard> guards, List<DocumentSnapshot> snapshots,
                                    Vendor vendor) {
        IntStream.range(0, guards.size())
                .filter(index -> !snapshots.get(index).exists())
                .forEach(index -> transaction.set(guards.get(index).reference(),
                        VendorDocuments.guardDocument(vendor.id(), vendor.updatedAt())));
    }

    private void appendHistory(Transaction transaction, VendorStatusHistory entry) {
        transaction.create(firestore.collection(FirestoreCollections.VENDOR_STATUS_HISTORY).document(entry.id()),
                VendorDocuments.toDocument(entry));
    }

    private Query filtered(VendorSearch search) {
        Query query = vendors();
        Optional<String> status = search.status().map(Enum::name);
        if (status.isPresent()) {
            query = query.whereEqualTo(VendorFields.STATUS, status.get());
        }
        if (search.createdFrom() != null) {
            query = query.whereGreaterThanOrEqualTo(VendorFields.CREATED_AT,
                    FirestoreValues.timestamp(search.createdFrom()));
        }
        if (search.createdTo() != null) {
            query = query.whereLessThan(VendorFields.CREATED_AT, FirestoreValues.timestamp(search.createdTo()));
        }
        if (search.searchToken().isPresent()) {
            query = query.whereArrayContains(VendorFields.SEARCH_TOKENS, search.searchToken().get());
        }
        return query;
    }

    private List<Guard> allGuards(Vendor vendor) {
        List<Guard> guards = new ArrayList<>();
        guards.add(new Guard(UniqueVendorKey.USER,
                firestore.collection(FirestoreCollections.UNIQUE_VENDOR_USERS).document(vendor.userId())));
        guards.addAll(profileGuards(vendor));
        return List.copyOf(guards);
    }

    private List<Guard> profileGuards(Vendor vendor) {
        return List.of(
                new Guard(UniqueVendorKey.STORE_NAME, storeNameGuard(vendor.profile().storeNameKey())),
                new Guard(UniqueVendorKey.SLUG, slugGuard(vendor.profile().slug())));
    }

    private DocumentReference storeNameGuard(String storeNameKey) {
        return firestore.collection(FirestoreCollections.UNIQUE_STORE_NAMES).document(storeNameKey);
    }

    private DocumentReference slugGuard(String slug) {
        return firestore.collection(FirestoreCollections.UNIQUE_VENDOR_SLUGS).document(slug);
    }

    private CollectionReference vendors() {
        return firestore.collection(FirestoreCollections.VENDORS);
    }

    private static DocumentReference[] references(List<Guard> guards) {
        return guards.stream().map(Guard::reference).toArray(DocumentReference[]::new);
    }

    private static Optional<UniqueVendorKey> firstHeldByOther(List<Guard> guards, List<DocumentSnapshot> snapshots,
                                                              String vendorId) {
        return IntStream.range(0, guards.size())
                .filter(index -> VendorDocuments.isHeldByOther(snapshots.get(index), vendorId))
                .mapToObj(index -> guards.get(index).key())
                .findFirst();
    }

    private static boolean isAlreadyExists(Throwable error) {
        Throwable cause = error;
        while (cause != null) {
            if (cause instanceof FirestoreException firestoreError && firestoreError.getStatus() != null
                    && firestoreError.getStatus().getCode() == Status.Code.ALREADY_EXISTS) {
                return true;
            }
            if (cause instanceof ApiException apiError
                    && apiError.getStatusCode().getCode() == StatusCode.Code.ALREADY_EXISTS) {
                return true;
            }
            cause = Objects.equals(cause.getCause(), cause) ? null : cause.getCause();
        }
        return false;
    }

    private record Guard(UniqueVendorKey key, DocumentReference reference) {
    }
}
