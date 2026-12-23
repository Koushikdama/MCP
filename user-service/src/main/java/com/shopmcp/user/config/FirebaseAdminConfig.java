package com.shopmcp.user.config;

import com.google.auth.oauth2.AccessToken;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.auth.FirebaseAuth;
import com.shopmcp.user.repository.support.FirebaseCredentials;
import com.shopmcp.user.util.Ids;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class FirebaseAdminConfig {

    private static final String APP_NAME_PREFIX = "user-service-";
    private static final String EMULATOR_ACCESS_TOKEN = "owner";

    @Bean(destroyMethod = "delete")
    FirebaseApp firebaseApp(FirebaseProperties properties) {
        FirebaseOptions options = FirebaseOptions.builder()
                .setProjectId(properties.projectId())
                .setCredentials(credentials(properties))
                .build();
        return FirebaseApp.initializeApp(options, APP_NAME_PREFIX + Ids.newId());
    }

    @Bean
    FirebaseAuth firebaseAuth(FirebaseApp firebaseApp) {
        return FirebaseAuth.getInstance(firebaseApp);
    }

    private static GoogleCredentials credentials(FirebaseProperties properties) {
        return properties.usesEmulator() ? GoogleCredentials.create(new AccessToken(EMULATOR_ACCESS_TOKEN, null))
                : FirebaseCredentials.load(properties);
    }
}
