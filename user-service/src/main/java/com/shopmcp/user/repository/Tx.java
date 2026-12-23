package com.shopmcp.user.repository;

import com.google.cloud.firestore.Transaction;

public final class Tx {

    private final Transaction transaction;

    Tx(Transaction transaction) {
        this.transaction = transaction;
    }

    Transaction transaction() {
        return transaction;
    }
}
