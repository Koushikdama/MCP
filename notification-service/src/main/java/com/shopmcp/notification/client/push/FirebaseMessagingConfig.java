package com.shopmcp.notification.client.push;

import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.messaging.FirebaseMessaging;
import com.shopmcp.notification.config.FirebaseProperties;
import com.shopmcp.notification.repository.support.FirebaseCredentials;
import com.shopmcp.notification.util.Ids;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "shopmcp.push", name = "sender", havingValue = "fcm")
public class FirebaseMessagingConfig {

    private static final String APP_NAME_PREFIX = "notification-push-";

    @Bean(destroyMethod = "delete")
    FirebaseApp pushFirebaseApp(FirebaseProperties properties) {
        FirebaseOptions options = FirebaseOptions.builder()
                .setCredentials(FirebaseCredentials.load(properties))
                .setProjectId(properties.projectId())
                .build();
        return FirebaseApp.initializeApp(options, APP_NAME_PREFIX + Ids.newId());
    }

    @Bean
    FirebaseMessaging firebaseMessaging(FirebaseApp pushFirebaseApp) {
        return FirebaseMessaging.getInstance(pushFirebaseApp);
    }
}
