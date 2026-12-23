package com.shopmcp.cart.repository;

import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.shopmcp.cart.entity.Cart;
import com.shopmcp.cart.entity.CartItem;
import com.shopmcp.cart.repository.support.FirestoreReactive;
import com.shopmcp.cart.repository.support.FirestoreValues;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Mono;

@Repository
public class CartRepository {

    public static final String COLLECTION = "carts";
    static final String ID = "id";
    static final String USER_ID = "userId";
    static final String ITEMS = "items";
    static final String PRODUCT_ID = "productId";
    static final String QUANTITY = "quantity";
    static final String ADDED_AT = "addedAt";
    static final String CREATED_AT = "createdAt";
    static final String UPDATED_AT = "updatedAt";

    private final Firestore firestore;

    public CartRepository(Firestore firestore) {
        this.firestore = firestore;
    }

    public Mono<Cart> findByUserId(String userId) {
        return FirestoreReactive.existing(() -> document(userId).get()).map(CartRepository::fromSnapshot);
    }

    public Mono<Cart> update(String userId, Function<Optional<Cart>, Cart> change) {
        DocumentReference reference = document(userId);
        return FirestoreReactive.transaction(firestore, transaction ->
                FirestoreReactive.mono(() -> transaction.get(reference))
                        .map(snapshot -> change.apply(snapshot.exists()
                                ? Optional.of(fromSnapshot(snapshot))
                                : Optional.empty()))
                        .map(cart -> {
                            transaction.set(reference, toDocument(cart));
                            return cart;
                        }));
    }

    public Mono<Void> deleteByUserId(String userId) {
        DocumentReference reference = document(userId);
        return FirestoreReactive.transaction(firestore, transaction -> {
            transaction.delete(reference);
            return Mono.just(reference.getId());
        }).then();
    }

    private DocumentReference document(String userId) {
        return firestore.collection(COLLECTION).document(userId);
    }

    static Map<String, Object> toDocument(Cart cart) {
        Map<String, Object> items = new LinkedHashMap<>();
        cart.items().forEach(item -> items.put(item.productId(), toItemFields(item)));
        Map<String, Object> document = new LinkedHashMap<>();
        document.put(ID, cart.userId());
        document.put(USER_ID, cart.userId());
        document.put(ITEMS, items);
        document.put(CREATED_AT, FirestoreValues.timestamp(cart.createdAt()));
        document.put(UPDATED_AT, FirestoreValues.timestamp(cart.updatedAt()));
        return document;
    }

    static Cart fromSnapshot(DocumentSnapshot snapshot) {
        return new Cart(snapshot.getString(USER_ID), items(snapshot.get(ITEMS)),
                FirestoreValues.instant(snapshot, CREATED_AT), FirestoreValues.instant(snapshot, UPDATED_AT));
    }

    private static Map<String, Object> toItemFields(CartItem item) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put(PRODUCT_ID, item.productId());
        fields.put(QUANTITY, (long) item.quantity());
        fields.put(ADDED_AT, FirestoreValues.timestamp(item.addedAt()));
        fields.put(UPDATED_AT, FirestoreValues.timestamp(item.updatedAt()));
        return fields;
    }

    private static List<CartItem> items(Object value) {
        if (!(value instanceof Map<?, ?> lines)) {
            return List.of();
        }
        return lines.entrySet().stream()
                .filter(entry -> entry.getValue() instanceof Map<?, ?>)
                .map(entry -> toItem(String.valueOf(entry.getKey()), (Map<?, ?>) entry.getValue()))
                .toList();
    }

    private static CartItem toItem(String productId, Map<?, ?> fields) {
        int quantity = fields.get(QUANTITY) instanceof Number number ? Math.toIntExact(number.longValue()) : 0;
        return new CartItem(productId, quantity, instant(fields.get(ADDED_AT)), instant(fields.get(UPDATED_AT)));
    }

    private static Instant instant(Object value) {
        if (value instanceof Timestamp timestamp) {
            return Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos());
        }
        return Instant.EPOCH;
    }
}
