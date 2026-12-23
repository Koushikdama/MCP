package com.shopmcp.payment.repository;

import com.google.api.gax.rpc.ApiException;
import com.google.api.gax.rpc.StatusCode;
import com.google.cloud.firestore.FirestoreException;
import io.grpc.Status;

final class FirestoreErrors {

    private FirestoreErrors() {
    }

    static boolean isAlreadyExists(Throwable error) {
        Throwable current = error;
        while (current != null) {
            if (isAlreadyExistsStatus(current)) {
                return true;
            }
            current = current.getCause() == current ? null : current.getCause();
        }
        return false;
    }

    private static boolean isAlreadyExistsStatus(Throwable error) {
        return switch (error) {
            case FirestoreException firestore when firestore.getStatus() != null ->
                    firestore.getStatus().getCode() == Status.Code.ALREADY_EXISTS;
            case ApiException api -> api.getStatusCode().getCode() == StatusCode.Code.ALREADY_EXISTS;
            default -> false;
        };
    }
}
