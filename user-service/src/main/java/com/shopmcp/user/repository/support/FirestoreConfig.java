package com.shopmcp.user.repository.support;

import com.google.cloud.firestore.Firestore;
import com.shopmcp.user.config.FirebaseProperties;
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
