package com.shopmcp.notification.repository.support;

import com.shopmcp.notification.config.FirebaseProperties;
import com.google.cloud.firestore.Firestore;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(FirebaseProperties.class)
public class FirestoreConfig {

    @Bean(destroyMethod = "close")
    Firestore firestore(FirebaseProperties properties) {
        return FirestoreFactory.create(properties);
    }
}
