package com.shopmcp.order.repository;

import com.google.cloud.firestore.AggregateField;
import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Query;
import com.shopmcp.order.entity.EarningStatus;
import com.shopmcp.order.entity.Payout;
import com.shopmcp.order.entity.VendorAccount;
import com.shopmcp.order.entity.VendorEarning;
import com.shopmcp.order.repository.support.FirestoreReactive;
import com.shopmcp.order.util.Money;
import com.shopmcp.order.web.PageQuery;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.function.Function;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public class PayoutRepository {

    private static final AggregateField.SumAggregateField NET_SUM = AggregateField.sum(EarningDocuments.NET_MINOR);

    private final Firestore firestore;

    public PayoutRepository(Firestore firestore) {
        this.firestore = firestore;
    }

    public Mono<Payout> pay(String vendorId, Instant now, int maxEarnings,
                            Function<List<VendorEarning>, Payout> payoutOf) {
        Query query = available(vendorId, now)
                .orderBy(EarningDocuments.AVAILABLE_AT, Query.Direction.ASCENDING)
                .limit(maxEarnings);
        return FirestoreReactive.transaction(firestore, transaction ->
                        FirestoreReactive.mono(() -> transaction.get(query)).map(result -> {
                            List<VendorEarning> earnings = result.getDocuments().stream()
                                    .map(EarningDocuments::earning)
                                    .toList();
                            Payout payout = payoutOf.apply(earnings);
                            EarningWrites.pay(firestore, transaction, payout, earnings);
                            return payout;
                        }))
                .onErrorMap(TransactionErrors::unwrap);
    }

    public Mono<BigDecimal> availableAmount(String vendorId, Instant now) {
        return FirestoreReactive.mono(() -> available(vendorId, now).aggregate(NET_SUM).get())
                .map(result -> Money.fromMinorUnits(
                        result.get(NET_SUM) instanceof Number number ? number.longValue() : 0L));
    }

    public Mono<VendorAccount> findAccount(String vendorId) {
        return FirestoreReactive.existing(() -> accounts().document(vendorId).get()).map(EarningDocuments::account);
    }

    public Flux<VendorAccount> findAccounts(PageQuery page) {
        return page(accounts().orderBy(EarningDocuments.UNPAID_MINOR, Query.Direction.DESCENDING), page)
                .map(EarningDocuments::account);
    }

    public Mono<Long> countAccounts() {
        return FirestoreReactive.count(accounts());
    }

    public Flux<VendorEarning> findEarnings(String vendorId, EarningStatus status, PageQuery page) {
        return page(newestFirst(earnings(vendorId, status)), page).map(EarningDocuments::earning);
    }

    public Mono<Long> countEarnings(String vendorId, EarningStatus status) {
        return FirestoreReactive.count(earnings(vendorId, status));
    }

    public Mono<Payout> findPayout(String payoutId) {
        return FirestoreReactive.existing(() -> firestore.collection(EarningDocuments.PAYOUTS).document(payoutId)
                .get()).map(EarningDocuments::payout);
    }

    public Flux<Payout> findPayouts(String vendorId, PageQuery page) {
        return page(newestFirst(payouts(vendorId)), page).map(EarningDocuments::payout);
    }

    public Mono<Long> countPayouts(String vendorId) {
        return FirestoreReactive.count(payouts(vendorId));
    }

    private Query available(String vendorId, Instant now) {
        return earnings(vendorId, EarningStatus.UNPAID)
                .whereLessThanOrEqualTo(EarningDocuments.AVAILABLE_AT, DocumentValues.timestamp(now));
    }

    private Query earnings(String vendorId, EarningStatus status) {
        Query query = ofVendor(firestore.collection(EarningDocuments.EARNINGS), vendorId);
        return status == null ? query : query.whereEqualTo(EarningDocuments.STATUS, status.name());
    }

    private Query payouts(String vendorId) {
        return ofVendor(firestore.collection(EarningDocuments.PAYOUTS), vendorId);
    }

    private CollectionReference accounts() {
        return firestore.collection(EarningDocuments.ACCOUNTS);
    }

    private static Query ofVendor(Query query, String vendorId) {
        return vendorId == null ? query : query.whereEqualTo(EarningDocuments.VENDOR_ID, vendorId);
    }

    private static Query newestFirst(Query query) {
        return query.orderBy(EarningDocuments.CREATED_AT, Query.Direction.DESCENDING);
    }

    private static Flux<DocumentSnapshot> page(Query query, PageQuery page) {
        return FirestoreReactive.documents(query.offset(page.offset()).limit(page.size()));
    }
}
