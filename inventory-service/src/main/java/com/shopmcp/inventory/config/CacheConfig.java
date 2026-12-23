package com.shopmcp.inventory.config;

import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class CacheConfig {

    @Bean
    AsyncCache<String, String> approvedVendorIdCache(InventoryProperties properties) {
        return Caffeine.newBuilder()
                .expireAfterWrite(properties.vendorCache().ttl())
                .maximumSize(properties.vendorCache().maxSize())
                .buildAsync();
    }
}
