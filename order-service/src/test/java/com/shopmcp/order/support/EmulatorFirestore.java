package com.shopmcp.order.support;

import com.google.cloud.firestore.Firestore;
import com.shopmcp.order.config.FirebaseProperties;
import com.shopmcp.order.repository.support.FirestoreFactory;
import com.shopmcp.order.util.Ids;

public final class EmulatorFirestore {

    public static final String HOST_VARIABLE = "FIRESTORE_EMULATOR_HOST";
    private static final String PROJECT_PREFIX = "demo-order-";
    private static final int PROJECT_SUFFIX_LENGTH = 8;

    private EmulatorFirestore() {
    }

    public static Firestore create() {
        String projectId = PROJECT_PREFIX + Ids.newId().substring(0, PROJECT_SUFFIX_LENGTH);
        return FirestoreFactory.create(new FirebaseProperties(projectId, null, System.getenv(HOST_VARIABLE), null));
    }
}
