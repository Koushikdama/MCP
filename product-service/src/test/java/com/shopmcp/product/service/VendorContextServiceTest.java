package com.shopmcp.product.service;

import static com.shopmcp.product.support.TestData.USER_A;
import static com.shopmcp.product.support.TestData.VENDOR_A;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.shopmcp.product.client.VendorClient;
import com.shopmcp.product.client.dto.VendorSummaryDto;
import com.shopmcp.product.exception.DownstreamUnavailableException;
import com.shopmcp.product.exception.VendorNotActiveException;
import com.shopmcp.product.support.TestData;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
class VendorContextServiceTest {

    @Mock
    private VendorClient vendorClient;

    private VendorContextService service;

    @BeforeEach
    void setUp() {
        AsyncCache<String, VendorSummaryDto> cache = Caffeine.newBuilder()
                .expireAfterWrite(Duration.ofSeconds(60))
                .buildAsync();
        service = new VendorContextService(vendorClient, cache);
    }

    @Test
    void approvedVendorIsCached() {
        when(vendorClient.findByUserId(USER_A)).thenReturn(Mono.just(TestData.vendor(VENDOR_A, USER_A, "APPROVED")));

        StepVerifier.create(service.requireApprovedVendor(TestData.vendorUser(USER_A))).expectNextCount(1)
                .verifyComplete();
        StepVerifier.create(service.requireApprovedVendor(TestData.vendorUser(USER_A))).expectNextCount(1)
                .verifyComplete();
        verify(vendorClient, times(1)).findByUserId(USER_A);
    }

    @Test
    void pendingVendorIsNotActive() {
        when(vendorClient.findByUserId(USER_A)).thenReturn(Mono.just(TestData.vendor(VENDOR_A, USER_A, "PENDING")));

        StepVerifier.create(service.requireApprovedVendor(TestData.vendorUser(USER_A)))
                .expectError(VendorNotActiveException.class)
                .verify();
    }

    @Test
    void missingProfileIsNotActiveAndNotCached() {
        when(vendorClient.findByUserId(USER_A)).thenReturn(Mono.empty());

        StepVerifier.create(service.requireApprovedVendor(TestData.vendorUser(USER_A)))
                .expectError(VendorNotActiveException.class)
                .verify();
        StepVerifier.create(service.requireApprovedVendor(TestData.vendorUser(USER_A)))
                .expectError(VendorNotActiveException.class)
                .verify();
        verify(vendorClient, times(2)).findByUserId(USER_A);
    }

    @Test
    void downstreamErrorsPropagateAndAreNotCached() {
        when(vendorClient.findByUserId(USER_A))
                .thenReturn(Mono.error(new DownstreamUnavailableException(VendorClient.SERVICE,
                        new IllegalStateException("down"))))
                .thenReturn(Mono.just(TestData.vendor(VENDOR_A, USER_A, "APPROVED")));

        StepVerifier.create(service.requireApprovedVendor(TestData.vendorUser(USER_A)))
                .expectError(DownstreamUnavailableException.class)
                .verify();
        StepVerifier.create(service.requireApprovedVendor(TestData.vendorUser(USER_A))).expectNextCount(1)
                .verifyComplete();
    }
}
