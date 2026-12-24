package com.shopmcp.cart.service;

import static com.shopmcp.cart.service.CartFixtures.AIRDOPES;
import static com.shopmcp.cart.service.CartFixtures.USER_ID;
import static com.shopmcp.cart.service.CartFixtures.product;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.cart.client.VendorClient;
import com.shopmcp.cart.client.dto.ProductSnapshotDto;
import com.shopmcp.cart.client.dto.VendorSummaryDto;
import com.shopmcp.cart.exception.DownstreamTimeoutException;
import com.shopmcp.cart.exception.OwnProductException;
import com.shopmcp.cart.security.GatewayPermissions;
import java.util.Set;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class OwnProductPolicyTest {

    private static final ProductSnapshotDto PRODUCT = product(AIRDOPES, "Airdopes", "1299.00", true);

    private final VendorClient vendorClient = mock(VendorClient.class);
    private final OwnProductPolicy policy = new OwnProductPolicy(vendorClient);

    @Test
    void storeOwnerCannotBuyTheirOwnProduct() {
        when(vendorClient.findByUserId(USER_ID)).thenReturn(Mono.just(new VendorSummaryDto(PRODUCT.vendorId())));

        StepVerifier.create(asStoreOwner()).expectError(OwnProductException.class).verify();
    }

    @Test
    void storeOwnerCanBuyFromAnotherStore() {
        when(vendorClient.findByUserId(USER_ID)).thenReturn(Mono.just(new VendorSummaryDto("another-store")));

        StepVerifier.create(asStoreOwner()).verifyComplete();
    }

    @Test
    void vendorServiceOutageLeavesTheCheckToCheckout() {
        when(vendorClient.findByUserId(USER_ID))
                .thenReturn(Mono.error(new DownstreamTimeoutException("vendor-service", null)));

        StepVerifier.create(asStoreOwner()).verifyComplete();
    }

    @Test
    void customersNeedNoStoreLookup() {
        StepVerifier.create(policy.requireOtherStore(USER_ID, PRODUCT)).verifyComplete();
        verify(vendorClient, never()).findByUserId(any());
    }

    private Mono<Void> asStoreOwner() {
        return policy.requireOtherStore(USER_ID, PRODUCT)
                .contextWrite(context -> GatewayPermissions.withPermissions(context, Set.of("store:manage")));
    }
}
