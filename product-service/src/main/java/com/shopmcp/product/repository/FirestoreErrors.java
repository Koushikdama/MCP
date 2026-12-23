package com.shopmcp.product.repository;

import com.google.api.gax.rpc.ApiException;
import com.google.api.gax.rpc.StatusCode;
import com.google.cloud.firestore.FirestoreException;
import com.shopmcp.product.exception.ShopException;
import io.grpc.Status;

final class FirestoreErrors {

    private FirestoreErrors() {
    }

    static Throwable unwrap(Throwable error) {
        Throwable current = error;
        while (current != null) {
            if (current instanceof ShopException || current instanceof UniqueConstraintViolationException) {
                return current;
            }
            current = current.getCause();
        }
        return error;
    }

    static boolean isAlreadyExists(Throwable error) {
        Throwable current = error;
        while (current != null) {
            if (current instanceof FirestoreException firestore && firestore.getStatus() != null
                    && firestore.getStatus().getCode() == Status.Code.ALREADY_EXISTS) {
                return true;
            }
            if (current instanceof ApiException api
                    && api.getStatusCode().getCode() == StatusCode.Code.ALREADY_EXISTS) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }
}
