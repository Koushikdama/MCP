package com.shopmcp.vendor.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.vendor.client.ProductClient;
import com.shopmcp.vendor.client.UserClient;
import com.shopmcp.vendor.client.dto.UserSummaryDto;
import com.shopmcp.vendor.client.dto.VisibilityUpdateResultDto;
import com.shopmcp.vendor.dto.request.InternalVendorSearchRequest;
import com.shopmcp.vendor.dto.response.VendorCountsResponse;
import com.shopmcp.vendor.entity.Vendor;
import com.shopmcp.vendor.entity.VendorStatus;
import com.shopmcp.vendor.entity.VendorStatusHistory;
import com.shopmcp.vendor.exception.DownstreamUnavailableException;
import com.shopmcp.vendor.exception.LinkedUserNotFoundException;
import com.shopmcp.vendor.exception.ShopException;
import com.shopmcp.vendor.exception.ValidationException;
import com.shopmcp.vendor.exception.VendorVersionConflictException;
import com.shopmcp.vendor.repository.VendorRepository;
import com.shopmcp.vendor.repository.VendorSearch;
import com.shopmcp.vendor.repository.VendorSortField;
import com.shopmcp.vendor.repository.VendorStatusHistoryRepository;
import com.shopmcp.vendor.security.CurrentUser;
import com.shopmcp.vendor.security.SystemRole;
import com.shopmcp.vendor.support.VendorFixtures;
import com.shopmcp.vendor.web.PageQuery;
import com.shopmcp.vendor.web.SortQuery;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
class VendorModerationServiceTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final String VENDOR_ID = "33333333-3333-4333-8333-333333333333";
    private static final String OWNER_ID = "11111111-1111-4111-8111-111111111111";
    private static final String ADMIN_ID = "44444444-4444-4444-8444-444444444444";
    private static final CurrentUser ADMIN = new CurrentUser(ADMIN_ID, "admin@example.com", "Admin",
            Set.of(SystemRole.ADMIN.name()), Set.of());
    private static final String REASON = "Multiple customer complaints";

    @Mock
    private VendorRepository vendorRepository;
    @Mock
    private VendorStatusHistoryRepository historyRepository;
    @Mock
    private UserClient userClient;
    @Mock
    private ProductClient productClient;
    @Mock
    private VendorNotifier vendorNotifier;
    @Captor
    private ArgumentCaptor<Vendor> vendorCaptor;
    @Captor
    private ArgumentCaptor<VendorStatusHistory> historyCaptor;

    private VendorModerationService service;

    @BeforeEach
    void setUp() {
        service = new VendorModerationService(vendorRepository, historyRepository, userClient, productClient,
                vendorNotifier, Clock.fixed(VendorFixtures.NOW, ZoneOffset.UTC));
    }

    @Test
    void approveGrantsRoleBeforeCommittingAndNotifiesOwner() {
        givenVendor(VendorStatus.PENDING);
        when(userClient.grantVendorRole(OWNER_ID)).thenReturn(Mono.just(userSummary()));
        givenUpdateSucceeds();
        givenHistory();
        when(vendorNotifier.approved(any())).thenReturn(Mono.empty());

        StepVerifier.create(service.approve(VENDOR_ID, ADMIN))
                .assertNext(response -> {
                    assertThat(response.status()).isEqualTo(VendorStatus.APPROVED);
                    assertThat(response.approvedBy()).isEqualTo(ADMIN_ID);
                    assertThat(response.approvedAt()).isEqualTo(VendorFixtures.NOW);
                    assertThat(response.statusHistory()).hasSize(1);
                })
                .expectComplete()
                .verify(TIMEOUT);

        InOrder order = inOrder(userClient, vendorRepository, vendorNotifier);
        order.verify(userClient).grantVendorRole(OWNER_ID);
        order.verify(vendorRepository).update(any(Vendor.class), any(VendorStatusHistory.class));
        order.verify(vendorNotifier).approved(any());
        assertThat(historyCaptor.getValue().fromStatus()).isEqualTo(VendorStatus.PENDING);
        assertThat(historyCaptor.getValue().toStatus()).isEqualTo(VendorStatus.APPROVED);
        assertThat(historyCaptor.getValue().changedBy()).isEqualTo(ADMIN_ID);
    }

    @Test
    void adminCannotApproveOrReactivateOwnStore() {
        CurrentUser owner = new CurrentUser(OWNER_ID, "owner@example.com", "Owner",
                Set.of(SystemRole.ADMIN.name()), Set.of());

        givenVendor(VendorStatus.PENDING);
        StepVerifier.create(service.approve(VENDOR_ID, owner))
                .expectErrorSatisfies(error -> assertCode(error, "CANNOT_APPROVE_OWN_STORE"))
                .verify(TIMEOUT);
        givenVendor(VendorStatus.SUSPENDED);
        StepVerifier.create(service.reactivate(VENDOR_ID, owner))
                .expectErrorSatisfies(error -> assertCode(error, "CANNOT_APPROVE_OWN_STORE"))
                .verify(TIMEOUT);

        verify(userClient, never()).grantVendorRole(anyString());
        verify(productClient, never()).setVendorVisibility(anyString(), anyBoolean());
        verify(vendorRepository, never()).update(any(Vendor.class), any(VendorStatusHistory.class));
    }

    @Test
    void approveOfNonPendingVendorFailsWithoutRemoteCall() {
        for (VendorStatus status : List.of(VendorStatus.APPROVED, VendorStatus.REJECTED, VendorStatus.SUSPENDED)) {
            givenVendor(status);

            StepVerifier.create(service.approve(VENDOR_ID, ADMIN))
                    .expectErrorSatisfies(error -> assertCode(error, "INVALID_VENDOR_STATE"))
                    .verify(TIMEOUT);
        }
        verify(userClient, never()).grantVendorRole(anyString());
    }

    @Test
    void approveKeepsVendorPendingWhenRoleGrantFails() {
        givenVendor(VendorStatus.PENDING);
        when(userClient.grantVendorRole(OWNER_ID))
                .thenReturn(Mono.error(new DownstreamUnavailableException(UserClient.SERVICE_NAME, null)));

        StepVerifier.create(service.approve(VENDOR_ID, ADMIN))
                .expectErrorSatisfies(error -> assertCode(error, "DOWNSTREAM_UNAVAILABLE"))
                .verify(TIMEOUT);
        verify(vendorRepository, never()).update(any(Vendor.class), any(VendorStatusHistory.class));
        verify(vendorNotifier, never()).approved(any());
    }

    @Test
    void approveOfUnknownLinkedUserReturnsUserNotFound() {
        givenVendor(VendorStatus.PENDING);
        when(userClient.grantVendorRole(OWNER_ID)).thenReturn(Mono.error(new LinkedUserNotFoundException(null)));

        StepVerifier.create(service.approve(VENDOR_ID, ADMIN))
                .expectErrorSatisfies(error -> assertCode(error, "USER_NOT_FOUND"))
                .verify(TIMEOUT);
    }

    @Test
    void approveLosingOptimisticLockReturnsInvalidState() {
        givenVendor(VendorStatus.PENDING);
        when(userClient.grantVendorRole(OWNER_ID)).thenReturn(Mono.just(userSummary()));
        when(vendorRepository.update(any(Vendor.class), any(VendorStatusHistory.class)))
                .thenReturn(Mono.error(new VendorVersionConflictException()));

        StepVerifier.create(service.approve(VENDOR_ID, ADMIN))
                .expectErrorSatisfies(error -> assertCode(error, "INVALID_VENDOR_STATE"))
                .verify(TIMEOUT);
        verify(vendorNotifier, never()).approved(any());
    }

    @Test
    void approveOfUnknownVendorReturnsNotFound() {
        when(vendorRepository.findById(VENDOR_ID)).thenReturn(Mono.empty());

        StepVerifier.create(service.approve(VENDOR_ID, ADMIN))
                .expectErrorSatisfies(error -> assertCode(error, "VENDOR_NOT_FOUND"))
                .verify(TIMEOUT);
    }

    @Test
    void rejectStoresReasonWithoutRemoteCall() {
        givenVendor(VendorStatus.PENDING);
        givenUpdateSucceeds();
        givenHistory();
        when(vendorNotifier.rejected(any())).thenReturn(Mono.empty());

        StepVerifier.create(service.reject(VENDOR_ID, REASON, ADMIN))
                .assertNext(response -> {
                    assertThat(response.status()).isEqualTo(VendorStatus.REJECTED);
                    assertThat(response.rejectionReason()).isEqualTo(REASON);
                })
                .expectComplete()
                .verify(TIMEOUT);
        assertThat(historyCaptor.getValue().reason()).isEqualTo(REASON);
        verify(userClient, never()).grantVendorRole(anyString());
        verify(productClient, never()).setVendorVisibility(anyString(), anyBoolean());
    }

    @Test
    void suspendHidesProductsFirstAndKeepsRole() {
        givenVendor(VendorStatus.APPROVED);
        when(productClient.setVendorVisibility(VENDOR_ID, false))
                .thenReturn(Mono.just(new VisibilityUpdateResultDto(12)));
        givenUpdateSucceeds();
        givenHistory();
        when(vendorNotifier.suspended(any())).thenReturn(Mono.empty());

        StepVerifier.create(service.suspend(VENDOR_ID, REASON, ADMIN))
                .assertNext(response -> {
                    assertThat(response.status()).isEqualTo(VendorStatus.SUSPENDED);
                    assertThat(response.suspensionReason()).isEqualTo(REASON);
                    assertThat(response.approvedBy()).isEqualTo("admin-1");
                })
                .expectComplete()
                .verify(TIMEOUT);

        InOrder order = inOrder(productClient, vendorRepository);
        order.verify(productClient).setVendorVisibility(VENDOR_ID, false);
        order.verify(vendorRepository).update(any(Vendor.class), any(VendorStatusHistory.class));
        verify(userClient, never()).grantVendorRole(anyString());
    }

    @Test
    void suspendKeepsVendorApprovedWhenProductServiceFails() {
        givenVendor(VendorStatus.APPROVED);
        when(productClient.setVendorVisibility(VENDOR_ID, false))
                .thenReturn(Mono.error(new DownstreamUnavailableException(ProductClient.SERVICE_NAME, null)));

        StepVerifier.create(service.suspend(VENDOR_ID, REASON, ADMIN))
                .expectErrorSatisfies(error -> assertCode(error, "DOWNSTREAM_UNAVAILABLE"))
                .verify(TIMEOUT);
        verify(vendorRepository, never()).update(any(Vendor.class), any(VendorStatusHistory.class));
    }

    @Test
    void suspendOfPendingVendorIsInvalid() {
        givenVendor(VendorStatus.PENDING);

        StepVerifier.create(service.suspend(VENDOR_ID, REASON, ADMIN))
                .expectErrorSatisfies(error -> assertCode(error, "INVALID_VENDOR_STATE"))
                .verify(TIMEOUT);
        verify(productClient, never()).setVendorVisibility(anyString(), anyBoolean());
    }

    @Test
    void reactivateShowsProductsAndClearsSuspensionReason() {
        givenVendor(VendorStatus.SUSPENDED);
        when(productClient.setVendorVisibility(VENDOR_ID, true))
                .thenReturn(Mono.just(new VisibilityUpdateResultDto(12)));
        givenUpdateSucceeds();
        givenHistory();
        when(vendorNotifier.reactivated(any())).thenReturn(Mono.empty());

        StepVerifier.create(service.reactivate(VENDOR_ID, ADMIN))
                .assertNext(response -> {
                    assertThat(response.status()).isEqualTo(VendorStatus.APPROVED);
                    assertThat(response.suspensionReason()).isNull();
                    assertThat(response.approvedBy()).isEqualTo("admin-1");
                })
                .expectComplete()
                .verify(TIMEOUT);
        assertThat(historyCaptor.getValue().fromStatus()).isEqualTo(VendorStatus.SUSPENDED);
    }

    @Test
    void reactivateOfApprovedOrPendingVendorIsInvalid() {
        for (VendorStatus status : List.of(VendorStatus.APPROVED, VendorStatus.PENDING)) {
            givenVendor(status);

            StepVerifier.create(service.reactivate(VENDOR_ID, ADMIN))
                    .expectErrorSatisfies(error -> assertCode(error, "INVALID_VENDOR_STATE"))
                    .verify(TIMEOUT);
        }
        verify(productClient, never()).setVendorVisibility(anyString(), anyBoolean());
    }

    @Test
    void listTranslatesSortAndFilters() {
        Vendor vendor = vendor(VendorStatus.PENDING);
        VendorSearch expected = new VendorSearch(Optional.of(VendorStatus.PENDING), Optional.of("kaveri"),
                VendorSortField.STORE_NAME, false);
        when(vendorRepository.search(expected, PageQuery.of(0, 20))).thenReturn(Flux.just(vendor));
        when(vendorRepository.count(expected)).thenReturn(Mono.just(1L));

        StepVerifier.create(service.list(VendorStatus.PENDING, "Kaveri", PageQuery.of(0, 20),
                        new SortQuery("storeName", false)))
                .assertNext(page -> assertThat(page.content()).singleElement()
                        .satisfies(item -> assertThat(item.statusHistory()).isNull()))
                .expectComplete()
                .verify(TIMEOUT);
    }

    @Test
    void countsVendorsByStatusAndPeriod() {
        when(vendorRepository.count(any())).thenReturn(Mono.just(1L), Mono.just(2L), Mono.just(3L), Mono.just(4L),
                Mono.just(5L));

        StepVerifier.create(service.counts(null, null))
                .expectNext(new VendorCountsResponse(10, 1, 2, 3, 4, 5))
                .expectComplete()
                .verify(TIMEOUT);
    }

    @Test
    void searchWithDateRangeNeedsCreationSort() {
        StepVerifier.create(service.search(new InternalVendorSearchRequest(null, null,
                        Instant.parse("2026-12-01T00:00:00Z"), null, null, null, "storeName,asc")))
                .expectError(ValidationException.class)
                .verify(TIMEOUT);
    }

    private void givenVendor(VendorStatus status) {
        when(vendorRepository.findById(VENDOR_ID)).thenReturn(Mono.just(vendor(status)));
    }

    private void givenUpdateSucceeds() {
        when(vendorRepository.update(vendorCaptor.capture(), historyCaptor.capture()))
                .thenAnswer(invocation -> Mono.just(invocation.<Vendor>getArgument(0).withVersion(1)));
    }

    private void givenHistory() {
        when(historyRepository.findByVendorIdOrderByCreatedAtAsc(VENDOR_ID))
                .thenAnswer(invocation -> Flux.just(historyCaptor.getValue()));
    }

    private static Vendor vendor(VendorStatus status) {
        return VendorFixtures.vendor(VENDOR_ID, OWNER_ID, "Kaveri Handlooms", "kaveri-handlooms", status);
    }

    private static UserSummaryDto userSummary() {
        return new UserSummaryDto(OWNER_ID, "owner@example.com", "Priya", "Nair", "+919845012345", "ACTIVE",
                List.of("USER", "VENDOR"));
    }

    private static void assertCode(Throwable error, String code) {
        assertThat(error).isInstanceOf(ShopException.class);
        assertThat(((ShopException) error).getCode()).isEqualTo(code);
    }
}
