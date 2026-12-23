package com.shopmcp.product.config;

import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.shopmcp.product.client.dto.VendorSummaryDto;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class VendorCacheConfig {

    private static final long MAX_ENTRIES = 10_000;

    @Bean
    AsyncCache<String, VendorSummaryDto> vendorCache(ProductProperties properties) {
        return Caffeine.newBuilder()
                .expireAfterWrite(properties.vendorCacheTtl())
                .maximumSize(MAX_ENTRIES)
                .buildAsync();
    }
}
