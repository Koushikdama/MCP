package com.shopmcp.product.support;

import com.google.cloud.firestore.Firestore;
import com.shopmcp.product.config.FirebaseProperties;
import com.shopmcp.product.repository.support.FirestoreFactory;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

public final class EmulatorSupport {

    public static final String EMULATOR_HOST_VARIABLE = "FIRESTORE_EMULATOR_HOST";
    private static final String DOCUMENTS_URL = "http://%s/emulator/v1/projects/%s/databases/(default)/documents";

    private EmulatorSupport() {
    }

    public static String emulatorHost() {
        return System.getenv(EMULATOR_HOST_VARIABLE);
    }

    public static Firestore connect(String projectId) {
        return FirestoreFactory.create(new FirebaseProperties(projectId, null, emulatorHost(), null));
    }

    public static void clear(String projectId) throws IOException, InterruptedException {
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpRequest request = HttpRequest.newBuilder(URI.create(DOCUMENTS_URL.formatted(emulatorHost(),
                    projectId))).DELETE().build();
            client.send(request, HttpResponse.BodyHandlers.discarding());
        }
    }
}
