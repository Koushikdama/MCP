package com.shopmcp.vendor.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.vendor.entity.Vendor;
import com.shopmcp.vendor.entity.VendorStatus;
import com.shopmcp.vendor.entity.VendorStatusHistory;
import com.shopmcp.vendor.exception.DuplicateVendorKeyException;
import com.shopmcp.vendor.exception.ShopException;
import com.shopmcp.vendor.exception.UniqueVendorKey;
import com.shopmcp.vendor.exception.VendorVersionConflictException;
import com.shopmcp.vendor.repository.VendorRepository;
import com.shopmcp.vendor.repository.VendorSearch;
import com.shopmcp.vendor.support.VendorFixtures;
import com.shopmcp.vendor.web.PageQuery;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
class VendorServiceTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final String USER_A = "11111111-1111-4111-8111-111111111111";
    private static final String USER_B = "22222222-2222-4222-8222-222222222222";
    private static final String VENDOR_ID = "33333333-3333-4333-8333-333333333333";

    @Mock
    private VendorRepository vendorRepository;
    @Mock
    private VendorNotifier vendorNotifier;
    @Captor
    private ArgumentCaptor<Vendor> vendorCaptor;
    @Captor
    private ArgumentCaptor<List<VendorStatusHistory>> historyCaptor;
    @Captor
    private ArgumentCaptor<VendorStatusHistory> singleHistoryCaptor;

    private VendorService vendorService;

    @BeforeEach
    void setUp() {
        vendorService = new VendorService(vendorRepository, new SlugGenerator(), vendorNotifier,
                Clock.fixed(VendorFixtures.NOW, ZoneOffset.UTC));
    }

    @Test
    void firstApplicationCreatesPendingVendorWithHistoryAndNotifiesAdmins() {
        when(vendorRepository.findByUserId(USER_A)).thenReturn(Mono.empty());
        when(vendorRepository.insert(vendorCaptor.capture(), historyCaptor.capture()))
                .thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));
        when(vendorNotifier.applicationReceived(any())).thenReturn(Mono.empty());

        StepVerifier.create(vendorService.apply(VendorFixtures.currentUser(USER_A),
                        VendorFixtures.applyRequest("  Kaveri   Handlooms ")))
                .assertNext(response -> {
                    assertThat(response.status()).isEqualTo(VendorStatus.PENDING);
                    assertThat(response.userId()).isEqualTo(USER_A);
                    assertThat(response.storeName()).isEqualTo("Kaveri Handlooms");
                    assertThat(response.slug()).isEqualTo("kaveri-handlooms");
                    assertThat(response.gstin()).isEqualTo(VendorFixtures.GSTIN);
                    assertThat(response.businessEmail()).isEqualTo("contact@kaverihandlooms.in");
                    assertThat(response.pickupAddress().country()).isEqualTo("IN");
                })
                .expectComplete()
                .verify(TIMEOUT);

        VendorStatusHistory history = historyCaptor.getValue().getFirst();
        assertThat(history.fromStatus()).isNull();
        assertThat(history.toStatus()).isEqualTo(VendorStatus.PENDING);
        assertThat(history.changedBy()).isEqualTo(USER_A);
        verify(vendorNotifier).applicationReceived(vendorCaptor.getValue());
    }

    @Test
    void duplicateApplicationWhilePendingIsRejected() {
        Vendor pending = VendorFixtures.vendor(VENDOR_ID, USER_A, "Kaveri Handlooms", "kaveri-handlooms",
                VendorStatus.PENDING);
        when(vendorRepository.findByUserId(USER_A)).thenReturn(Mono.just(pending));

        StepVerifier.create(vendorService.apply(VendorFixtures.currentUser(USER_A),
                        VendorFixtures.applyRequest("Kaveri Handlooms")))
                .expectErrorSatisfies(error -> assertCode(error, "VENDOR_APPLICATION_EXISTS"))
                .verify(TIMEOUT);

        verify(vendorRepository, never()).insert(any(), anyList());
        verify(vendorNotifier, never()).applicationReceived(any());
    }

    @Test
    void approvedOrSuspendedVendorCannotApplyAgain() {
        for (VendorStatus status : List.of(VendorStatus.APPROVED, VendorStatus.SUSPENDED)) {
            Vendor vendor = VendorFixtures.vendor(VENDOR_ID, USER_A, "Kaveri Handlooms", "kaveri-handlooms", status);
            when(vendorRepository.findByUserId(USER_A)).thenReturn(Mono.just(vendor));

            StepVerifier.create(vendorService.apply(VendorFixtures.currentUser(USER_A),
                            VendorFixtures.applyRequest("Kaveri Handlooms")))
                    .expectErrorSatisfies(error -> assertCode(error, "VENDOR_APPLICATION_EXISTS"))
                    .verify(TIMEOUT);
        }
    }

    @Test
    void concurrentApplicationBySameUserMapsToApplicationExists() {
        when(vendorRepository.findByUserId(USER_A)).thenReturn(Mono.empty());
        when(vendorRepository.insert(any(), anyList()))
                .thenReturn(Mono.error(new DuplicateVendorKeyException(UniqueVendorKey.USER)));

        StepVerifier.create(vendorService.apply(VendorFixtures.currentUser(USER_A),
                        VendorFixtures.applyRequest("Kaveri Handlooms")))
                .expectErrorSatisfies(error -> assertCode(error, "VENDOR_APPLICATION_EXISTS"))
                .verify(TIMEOUT);
    }

    @Test
    void storeNameConflictMapsToStoreNameTaken() {
        when(vendorRepository.findByUserId(USER_B)).thenReturn(Mono.empty());
        when(vendorRepository.insert(any(), anyList()))
                .thenReturn(Mono.error(new DuplicateVendorKeyException(UniqueVendorKey.STORE_NAME)));

        StepVerifier.create(vendorService.apply(VendorFixtures.currentUser(USER_B),
                        VendorFixtures.applyRequest("KAVERI handlooms")))
                .expectErrorSatisfies(error -> assertCode(error, "STORE_NAME_TAKEN"))
                .verify(TIMEOUT);
        verify(vendorNotifier, never()).applicationReceived(any());
    }

    @Test
    void slugConflictMapsToStoreNameTaken() {
        when(vendorRepository.findByUserId(USER_B)).thenReturn(Mono.empty());
        when(vendorRepository.insert(any(), anyList()))
                .thenReturn(Mono.error(new DuplicateVendorKeyException(UniqueVendorKey.SLUG)));

        StepVerifier.create(vendorService.apply(VendorFixtures.currentUser(USER_B),
                        VendorFixtures.applyRequest("Kaveri-Handlooms")))
                .expectErrorSatisfies(error -> assertCode(error, "STORE_NAME_TAKEN"))
                .verify(TIMEOUT);
    }

    @Test
    void reapplicationAfterRejectionReusesRowAndClearsReason() {
        Vendor rejected = VendorFixtures.vendor(VENDOR_ID, USER_A, "Old Name", "old-name", VendorStatus.REJECTED);
        when(vendorRepository.findByUserId(USER_A)).thenReturn(Mono.just(rejected));
        when(vendorRepository.update(vendorCaptor.capture(), singleHistoryCaptor.capture()))
                .thenAnswer(invocation -> Mono.just(invocation.<Vendor>getArgument(0).withVersion(1)));
        when(vendorNotifier.applicationReceived(any())).thenReturn(Mono.empty());

        StepVerifier.create(vendorService.apply(VendorFixtures.currentUser(USER_A),
                        VendorFixtures.applyRequest("Kaveri Handlooms")))
                .assertNext(response -> {
                    assertThat(response.id()).isEqualTo(VENDOR_ID);
                    assertThat(response.status()).isEqualTo(VendorStatus.PENDING);
                    assertThat(response.rejectionReason()).isNull();
                    assertThat(response.slug()).isEqualTo("kaveri-handlooms");
                })
                .expectComplete()
                .verify(TIMEOUT);

        assertThat(singleHistoryCaptor.getValue().fromStatus()).isEqualTo(VendorStatus.REJECTED);
        assertThat(singleHistoryCaptor.getValue().toStatus()).isEqualTo(VendorStatus.PENDING);
    }

    @Test
    void reapplicationLosingRaceMapsToApplicationExists() {
        Vendor rejected = VendorFixtures.vendor(VENDOR_ID, USER_A, "Old Name", "old-name", VendorStatus.REJECTED);
        when(vendorRepository.findByUserId(USER_A)).thenReturn(Mono.just(rejected));
        when(vendorRepository.update(any(Vendor.class), any(VendorStatusHistory.class)))
                .thenReturn(Mono.error(new VendorVersionConflictException()));

        StepVerifier.create(vendorService.apply(VendorFixtures.currentUser(USER_A),
                        VendorFixtures.applyRequest("Kaveri Handlooms")))
                .expectErrorSatisfies(error -> assertCode(error, "VENDOR_APPLICATION_EXISTS"))
                .verify(TIMEOUT);
    }

    @Test
    void getMineReturnsOnlyTheCallersVendor() {
        when(vendorRepository.findByUserId(USER_B)).thenReturn(Mono.empty());

        StepVerifier.create(vendorService.getMine(VendorFixtures.currentUser(USER_B)))
                .expectErrorSatisfies(error -> assertCode(error, "VENDOR_NOT_FOUND"))
                .verify(TIMEOUT);
        verify(vendorRepository, never()).findById(any());
    }

    @Test
    void updateMineRequiresApprovedStatus() {
        Vendor suspended = VendorFixtures.vendor(VENDOR_ID, USER_A, "Kaveri Handlooms", "kaveri-handlooms",
                VendorStatus.SUSPENDED);
        when(vendorRepository.findByUserId(USER_A)).thenReturn(Mono.just(suspended));

        StepVerifier.create(vendorService.updateMine(VendorFixtures.currentUser(USER_A),
                        VendorFixtures.updateRequest("Kaveri Handlooms")))
                .expectErrorSatisfies(error -> assertCode(error, "VENDOR_NOT_ACTIVE"))
                .verify(TIMEOUT);
        verify(vendorRepository, never()).update(any(Vendor.class));
    }

    @Test
    void updateMineRegeneratesSlugAndKeepsGstin() {
        Vendor approved = VendorFixtures.vendor(VENDOR_ID, USER_A, "Kaveri Handlooms", "kaveri-handlooms",
                VendorStatus.APPROVED);
        when(vendorRepository.findByUserId(USER_A)).thenReturn(Mono.just(approved));
        when(vendorRepository.update(vendorCaptor.capture()))
                .thenAnswer(invocation -> Mono.just(invocation.<Vendor>getArgument(0).withVersion(1)));

        StepVerifier.create(vendorService.updateMine(VendorFixtures.currentUser(USER_A),
                        VendorFixtures.updateRequest("Kaveri Silks")))
                .assertNext(response -> {
                    assertThat(response.slug()).isEqualTo("kaveri-silks");
                    assertThat(response.gstin()).isEqualTo(VendorFixtures.GSTIN);
                    assertThat(response.status()).isEqualTo(VendorStatus.APPROVED);
                })
                .expectComplete()
                .verify(TIMEOUT);
    }

    @Test
    void updateMineMapsConflicts() {
        Vendor approved = VendorFixtures.vendor(VENDOR_ID, USER_A, "Kaveri Handlooms", "kaveri-handlooms",
                VendorStatus.APPROVED);
        when(vendorRepository.findByUserId(USER_A)).thenReturn(Mono.just(approved));
        when(vendorRepository.update(any(Vendor.class)))
                .thenReturn(Mono.error(new DuplicateVendorKeyException(UniqueVendorKey.STORE_NAME)))
                .thenReturn(Mono.error(new VendorVersionConflictException()));

        StepVerifier.create(vendorService.updateMine(VendorFixtures.currentUser(USER_A),
                        VendorFixtures.updateRequest("Acme Audio")))
                .expectErrorSatisfies(error -> assertCode(error, "STORE_NAME_TAKEN"))
                .verify(TIMEOUT);
        StepVerifier.create(vendorService.updateMine(VendorFixtures.currentUser(USER_A),
                        VendorFixtures.updateRequest("Acme Audio")))
                .expectErrorSatisfies(error -> assertCode(error, "INVALID_VENDOR_STATE"))
                .verify(TIMEOUT);
    }

    @Test
    void publicDetailHidesVendorsThatAreNotApproved() {
        for (VendorStatus status : List.of(VendorStatus.PENDING, VendorStatus.REJECTED, VendorStatus.SUSPENDED)) {
            when(vendorRepository.findById(VENDOR_ID)).thenReturn(Mono.just(
                    VendorFixtures.vendor(VENDOR_ID, USER_A, "Kaveri Handlooms", "kaveri-handlooms", status)));

            StepVerifier.create(vendorService.getApproved(VENDOR_ID))
                    .expectErrorSatisfies(error -> assertCode(error, "VENDOR_NOT_FOUND"))
                    .verify(TIMEOUT);
        }
    }

    @Test
    void publicListSearchesApprovedVendorsByStoreName() {
        Vendor approved = VendorFixtures.vendor(VENDOR_ID, USER_A, "Kaveri Handlooms", "kaveri-handlooms",
                VendorStatus.APPROVED);
        VendorSearch expected = VendorSearch.approvedByStoreName(Optional.of("handloom"));
        when(vendorRepository.search(expected, PageQuery.of(0, 10))).thenReturn(Flux.just(approved));
        when(vendorRepository.count(expected)).thenReturn(Mono.just(1L));

        StepVerifier.create(vendorService.listApproved("Handloom", PageQuery.of(0, 10)))
                .assertNext(page -> {
                    assertThat(page.totalElements()).isEqualTo(1);
                    assertThat(page.content()).singleElement()
                            .satisfies(vendor -> assertThat(vendor.memberSince()).isEqualTo(VendorFixtures.NOW));
                })
                .expectComplete()
                .verify(TIMEOUT);
    }

    @Test
    void batchLookupDeduplicatesIds() {
        Vendor vendor = VendorFixtures.vendor(VENDOR_ID, USER_A, "Kaveri Handlooms", "kaveri-handlooms",
                VendorStatus.PENDING);
        when(vendorRepository.findAllById(List.of(VENDOR_ID))).thenReturn(Flux.just(vendor));

        StepVerifier.create(vendorService.findByIds(List.of(VENDOR_ID, VENDOR_ID)))
                .assertNext(summary -> assertThat(summary.status()).isEqualTo(VendorStatus.PENDING))
                .expectComplete()
                .verify(TIMEOUT);
    }

    private static void assertCode(Throwable error, String code) {
        assertThat(error).isInstanceOf(ShopException.class);
        assertThat(((ShopException) error).getCode()).isEqualTo(code);
    }
}
