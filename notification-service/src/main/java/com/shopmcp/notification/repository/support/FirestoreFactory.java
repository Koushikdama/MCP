package com.shopmcp.notification.repository.support;

import com.google.api.gax.grpc.InstantiatingGrpcChannelProvider;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.FirestoreOptions;
import com.shopmcp.notification.config.FirebaseProperties;
import io.grpc.ManagedChannelBuilder;

public final class FirestoreFactory {

    private FirestoreFactory() {
    }

    public static Firestore create(FirebaseProperties properties) {
        if (properties.projectId() == null || properties.projectId().isBlank()) {
            throw new IllegalStateException("shopmcp.firebase.project-id must be set");
        }
        FirestoreOptions.Builder builder = FirestoreOptions.newBuilder()
                .setProjectId(properties.projectId())
                .setDatabaseId(properties.databaseId());
        if (properties.usesEmulator()) {
            builder.setEmulatorHost(properties.emulatorHost())
                    .setCredentials(new FirestoreOptions.EmulatorCredentials())
                    .setChannelProvider(InstantiatingGrpcChannelProvider.newBuilder()
                            .setEndpoint(properties.emulatorHost())
                            .setChannelConfigurator(ManagedChannelBuilder::usePlaintext)
                            .build());
        } else {
            builder.setCredentials(FirebaseCredentials.load(properties));
        }
        return builder.build().getService();
    }
}
