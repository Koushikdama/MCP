package com.shopmcp.user.support;

import com.google.cloud.firestore.Firestore;
import com.shopmcp.user.config.FirebaseProperties;
import com.shopmcp.user.repository.support.FirestoreFactory;
import com.shopmcp.user.util.Ids;

public final class EmulatorFirestore {

    public static final String EMULATOR_HOST_VARIABLE = "FIRESTORE_EMULATOR_HOST";

    private EmulatorFirestore() {
    }

    public static Firestore connect() {
        return FirestoreFactory.create(new FirebaseProperties("demo-user-service-" + Ids.newId().substring(0, 8),
                null, System.getenv(EMULATOR_HOST_VARIABLE), null));
    }
}
