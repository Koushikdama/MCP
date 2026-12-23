package com.shopmcp.notification.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("shopmcp.firebase")
public record FirebaseProperties(String projectId, String credentialsPath, String emulatorHost, String databaseId) {

    public static final String DEFAULT_DATABASE_ID = "(default)";

    public FirebaseProperties {
        databaseId = databaseId == null || databaseId.isBlank() ? DEFAULT_DATABASE_ID : databaseId;
    }

    public boolean usesEmulator() {
        return emulatorHost != null && !emulatorHost.isBlank();
    }
}
