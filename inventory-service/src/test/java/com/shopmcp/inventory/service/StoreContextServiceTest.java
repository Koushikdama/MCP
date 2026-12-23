package com.shopmcp.inventory.service;

import static com.shopmcp.inventory.support.Fixtures.USER_ID;
import static com.shopmcp.inventory.support.Fixtures.VENDOR_ID;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.shopmcp.inventory.client.VendorClient;
import com.shopmcp.inventory.client.dto.VendorSummaryDto;
import com.shopmcp.inventory.exception.DownstreamUnavailableException;
import com.shopmcp.inventory.exception.VendorNotActiveException;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
class StoreContextServiceTest {

    @Mock
    private VendorClient vendorClient;

    private StoreContextService service;

    @BeforeEach
    void setUp() {
        service = new StoreContextService(vendorClient,
                Caffeine.newBuilder().expireAfterWrite(Duration.ofSeconds(60)).buildAsync());
    }

    @Test
    void approvedVendorIsResolvedAndCached() {
        when(vendorClient.findByUserId(USER_ID)).thenReturn(Mono.just(vendor("APPROVED")));

        StepVerifier.create(service.requireStoreId(USER_ID)).expectNext(VENDOR_ID).verifyComplete();
        StepVerifier.create(service.requireStoreId(USER_ID)).expectNext(VENDOR_ID).verifyComplete();

        verify(vendorClient, times(1)).findByUserId(USER_ID);
    }

    @Test
    void suspendedVendorIsNotActiveAndNotCached() {
        when(vendorClient.findByUserId(USER_ID)).thenReturn(Mono.just(vendor("SUSPENDED")));

        StepVerifier.create(service.requireStoreId(USER_ID)).expectError(VendorNotActiveException.class)
                .verify();
        StepVerifier.create(service.requireStoreId(USER_ID)).expectError(VendorNotActiveException.class)
                .verify();

        verify(vendorClient, times(2)).findByUserId(USER_ID);
    }

    @Test
    void missingVendorProfileIsNotActive() {
        when(vendorClient.findByUserId(USER_ID)).thenReturn(Mono.empty());

        StepVerifier.create(service.requireStoreId(USER_ID)).expectError(VendorNotActiveException.class)
                .verify();
    }

    @Test
    void vendorServiceOutageIsPropagated() {
        when(vendorClient.findByUserId(USER_ID))
                .thenReturn(Mono.error(new DownstreamUnavailableException(VendorClient.SERVICE_NAME, null)));

        StepVerifier.create(service.requireStoreId(USER_ID))
                .expectError(DownstreamUnavailableException.class)
                .verify();
    }

    private static VendorSummaryDto vendor(String status) {
        return new VendorSummaryDto(VENDOR_ID, USER_ID, "Sharma Electronics", status);
    }
}
