package com.shopmcp.notification.repository.support;

import com.google.auth.oauth2.GoogleCredentials;
import com.shopmcp.notification.config.FirebaseProperties;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class FirebaseCredentials {

    private FirebaseCredentials() {
    }

    public static GoogleCredentials load(FirebaseProperties properties) {
        if (properties.credentialsPath() == null || properties.credentialsPath().isBlank()) {
            throw new IllegalStateException("shopmcp.firebase.credentials-path must be set when no emulator is used");
        }
        try (InputStream stream = Files.newInputStream(Path.of(properties.credentialsPath()))) {
            return GoogleCredentials.fromStream(stream);
        } catch (IOException exception) {
            throw new UncheckedIOException("Cannot read Firebase credentials", exception);
        }
    }
}
