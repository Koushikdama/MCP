package com.shopmcp.vendor.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.cloud.firestore.Firestore;
import com.shopmcp.vendor.dto.response.PageResponse;
import com.shopmcp.vendor.dto.response.VendorDetailResponse;
import com.shopmcp.vendor.dto.response.VendorResponse;
import com.shopmcp.vendor.dto.response.VendorSummaryResponse;
import com.shopmcp.vendor.entity.Vendor;
import com.shopmcp.vendor.entity.VendorStatus;
import com.shopmcp.vendor.entity.VendorStatusHistory;
import com.shopmcp.vendor.exception.VendorNotActiveException;
import com.shopmcp.vendor.exception.VendorNotFoundException;
import com.shopmcp.vendor.mapper.VendorMapper;
import com.shopmcp.vendor.security.InternalHeaders;
import com.shopmcp.vendor.security.Permission;
import com.shopmcp.vendor.service.VendorModerationService;
import com.shopmcp.vendor.service.VendorService;
import com.shopmcp.vendor.support.GatewayHeaders;
import com.shopmcp.vendor.support.VendorFixtures;
import com.shopmcp.vendor.web.SortQuery;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@SpringBootTest
@AutoConfigureWebTestClient
class VendorControllersTest {

    private static final String USER_A = "11111111-1111-4111-8111-111111111111";
    private static final String STAFF_ID = "44444444-4444-4444-8444-444444444444";
    private static final String VENDOR_ID = "33333333-3333-4333-8333-333333333333";
    private static final String APPLY_BODY = """
            {
              "storeName": "Kaveri Handlooms",
              "description": "Handwoven Mysore silk sarees.",
              "businessEmail": "contact@kaverihandlooms.in",
              "businessPhone": "+919845012345",
              "gstin": "29AAKCK4521M1ZQ",
              "status": "APPROVED",
              "userId": "someone-else",
              "pickupAddress": { "line1": "No. 18, Silk Weavers Colony", "city": "Mysuru",
                                 "state": "Karnataka", "postalCode": "570008", "country": "US" }
            }
            """;
    private static final String UPDATE_BODY = """
            {
              "storeName": "Kaveri Silks",
              "businessEmail": "contact@kaverihandlooms.in",
              "businessPhone": "+919845012345",
              "pickupAddress": { "line1": "No. 18, Silk Weavers Colony", "city": "Mysuru",
                                 "state": "Karnataka", "postalCode": "570008" }
            }
            """;
    private static final String REASON_BODY = "{\"reason\":\"Counterfeit complaints\"}";

    @Autowired
    private WebTestClient webTestClient;
    @MockitoBean
    private VendorService vendorService;
    @MockitoBean
    private VendorModerationService vendorModerationService;
    @MockitoBean
    private Firestore firestore;

    @Test
    void apiDocsOfferSignInOnVendorReads() {
        webTestClient.get().uri("/v3/api-docs")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.paths['/api/vendors'].get.security[*].oauth2").isNotEmpty()
                .jsonPath("$.paths['/api/vendors/{vendorId}'].get.security[*].oauth2").isNotEmpty();
    }

    @Test
    void ratingUpdateIsStoredAndValidated() {
        when(vendorService.updateRating(eq(VENDOR_ID), argThat(request -> request != null && request.count() == 3)))
                .thenReturn(Mono.empty());

        webTestClient.put().uri("/internal/vendors/{vendorId}/rating", VENDOR_ID)
                .contentType(MediaType.APPLICATION_JSON).bodyValue("{\"average\":4.7,\"count\":3}")
                .exchange()
                .expectStatus().isNoContent();
        webTestClient.put().uri("/internal/vendors/{vendorId}/rating", VENDOR_ID)
                .contentType(MediaType.APPLICATION_JSON).bodyValue("{\"average\":5.1,\"count\":3}")
                .exchange()
                .expectStatus().isBadRequest();
    }

    @Test
    void publicListNeedsNoTokenAndHidesPrivateFields() {
        givenPublicList();

        webTestClient.get().uri("/api/vendors?search=audio")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.content[0].storeName").isEqualTo("Kaveri Handlooms")
                .jsonPath("$.content[0].ratingAverage").isEqualTo(0.0)
                .jsonPath("$.content[0].businessEmail").doesNotExist()
                .jsonPath("$.content[0].gstin").doesNotExist()
                .jsonPath("$.content[0].status").doesNotExist()
                .jsonPath("$.content[0].userId").doesNotExist()
                .jsonPath("$.totalElements").isEqualTo(1);
        verify(vendorModerationService, never()).list(any(), any(), any(), any());
    }

    @Test
    void publicListIgnoresStatusAndSortFilters() {
        givenPublicList();

        webTestClient.get().uri("/api/vendors?search=audio&status=PENDING&sort=gstin,asc")
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.content[0].status").doesNotExist();
        verify(vendorModerationService, never()).list(any(), any(), any(), any());
    }

    @Test
    void listWithForwardedVendorsReadShowsEveryStatusAndPrivateFields() {
        VendorDetailResponse item = VendorMapper.toDetail(vendor(VendorStatus.PENDING), List.of());
        when(vendorModerationService.list(eq(VendorStatus.PENDING), eq(null), any(),
                eq(new SortQuery(VendorModerationService.SORT_CREATED_AT, false))))
                .thenReturn(Mono.just(PageResponse.of(List.of(item), 0, 20, 1)));

        webTestClient.get().uri("/api/vendors?status=PENDING&sort=createdAt,asc")
                .headers(GatewayHeaders.staff(STAFF_ID, Permission.VENDORS_READ))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.content[0].status").isEqualTo("PENDING")
                .jsonPath("$.content[0].gstin").isEqualTo(VendorFixtures.GSTIN)
                .jsonPath("$.content[0].userId").isEqualTo(USER_A)
                .jsonPath("$.content[0].storeName").isEqualTo("Kaveri Handlooms")
                .jsonPath("$.content[0].statusHistory").doesNotExist();
        verify(vendorService, never()).listApproved(any(), any());
    }

    @Test
    void listWithoutVendorsReadStaysPublicForSignedInCaller() {
        givenPublicList();

        webTestClient.get().uri("/api/vendors?search=audio")
                .headers(GatewayHeaders.vendor(USER_A, Permission.VENDORS_MANAGE))
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.content[0].gstin").doesNotExist();
        verify(vendorModerationService, never()).list(any(), any(), any(), any());
    }

    @Test
    void publicListRejectsOversizedPage() {
        webTestClient.get().uri("/api/vendors?size=101")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void publicListRejectsLongSearch() {
        webTestClient.get().uri("/api/vendors?search=" + "a".repeat(101))
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void listWithVendorsReadRejectsUnknownStatusAndSort() {
        webTestClient.get().uri("/api/vendors?status=ACTIVE")
                .headers(GatewayHeaders.permissions(Permission.VENDORS_READ))
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");
        webTestClient.get().uri("/api/vendors?sort=gstin,asc")
                .headers(GatewayHeaders.permissions(Permission.VENDORS_READ))
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void publicDetailOfHiddenVendorIsNotFound() {
        when(vendorService.getApproved(VENDOR_ID)).thenReturn(Mono.error(VendorNotFoundException.byId()));

        webTestClient.get().uri("/api/vendors/{id}", VENDOR_ID)
                .exchange()
                .expectStatus().isNotFound()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody().jsonPath("$.code").isEqualTo("VENDOR_NOT_FOUND");
        verify(vendorModerationService, never()).get(anyString());
    }

    @Test
    void publicDetailHidesPrivateFields() {
        when(vendorService.getApproved(VENDOR_ID))
                .thenReturn(Mono.just(VendorMapper.toPublic(vendor(VendorStatus.APPROVED))));

        webTestClient.get().uri("/api/vendors/{id}", VENDOR_ID)
                .headers(GatewayHeaders.user(USER_A))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.city").isEqualTo("Mysuru")
                .jsonPath("$.memberSince").exists()
                .jsonPath("$.businessPhone").doesNotExist()
                .jsonPath("$.status").doesNotExist()
                .jsonPath("$.statusHistory").doesNotExist();
    }

    @Test
    void detailWithVendorsReadShowsAnyStatusAndHistory() {
        Vendor pending = vendor(VendorStatus.PENDING);
        VendorStatusHistory history = VendorStatusHistory.of(VENDOR_ID, null, VendorStatus.PENDING, null, USER_A,
                VendorFixtures.NOW);
        when(vendorModerationService.get(VENDOR_ID))
                .thenReturn(Mono.just(VendorMapper.toDetail(pending, List.of(history))));

        webTestClient.get().uri("/api/vendors/{id}", VENDOR_ID)
                .headers(GatewayHeaders.admin(STAFF_ID, Permission.VENDORS_READ, Permission.VENDORS_MANAGE))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.status").isEqualTo("PENDING")
                .jsonPath("$.gstin").isEqualTo(VendorFixtures.GSTIN)
                .jsonPath("$.statusHistory.length()").isEqualTo(1)
                .jsonPath("$.memberSince").doesNotExist();
        verify(vendorService, never()).getApproved(anyString());
    }

    @Test
    void detailWithVendorsReadOfUnknownVendorIsNotFound() {
        when(vendorModerationService.get(VENDOR_ID)).thenReturn(Mono.error(VendorNotFoundException.byId()));

        webTestClient.get().uri("/api/vendors/{id}", VENDOR_ID)
                .headers(GatewayHeaders.permissions(Permission.VENDORS_READ))
                .exchange()
                .expectStatus().isNotFound()
                .expectBody().jsonPath("$.code").isEqualTo("VENDOR_NOT_FOUND");
    }

    @Test
    void publicDetailRejectsMalformedId() {
        webTestClient.get().uri("/api/vendors/not-a-uuid")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void myProfileRequiresToken() {
        webTestClient.get().uri("/api/vendors/me")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.code").isEqualTo("UNAUTHORIZED");
        verify(vendorService, never()).getMine(any());
    }

    @Test
    void applyRequiresToken() {
        webTestClient.post().uri("/api/vendors/apply")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(APPLY_BODY)
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void applyCreatesApplicationForTokenSubjectAndIgnoresForbiddenFields() {
        VendorResponse response = VendorMapper.toOwner(vendor(VendorStatus.PENDING));
        when(vendorService.apply(argThat(user -> USER_A.equals(user.userId())),
                argThat(request -> request.pickupAddress().postalCode().equals("570008"))))
                .thenReturn(Mono.just(response));

        webTestClient.post().uri("/api/vendors/apply")
                .headers(GatewayHeaders.user(USER_A))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(APPLY_BODY)
                .exchange()
                .expectStatus().isCreated()
                .expectHeader().valueEquals(HttpHeaders.LOCATION, "/api/vendors/me")
                .expectBody()
                .jsonPath("$.status").isEqualTo("PENDING")
                .jsonPath("$.userId").isEqualTo(USER_A)
                .jsonPath("$.pickupAddress.country").isEqualTo("IN")
                .jsonPath("$.rejectionReason").doesNotExist();
    }

    @Test
    void applyUsesIdentityForwardedByGateway() {
        VendorResponse response = VendorMapper.toOwner(vendor(VendorStatus.PENDING));
        when(vendorService.apply(argThat(user -> USER_A.equals(user.userId())
                        && "asha.rao+shop@example.com".equals(user.email())
                        && "Asha Rão".equals(user.name())
                        && user.isVendor()
                        && user.hasPermission(Permission.VENDORS_READ)),
                any()))
                .thenReturn(Mono.just(response));

        webTestClient.post().uri("/api/vendors/apply")
                .header(InternalHeaders.USER_ID, USER_A)
                .header(InternalHeaders.USER_EMAIL, "asha.rao%2Bshop%40example.com")
                .header(InternalHeaders.USER_NAME, "Asha+R%C3%A3o")
                .header(InternalHeaders.USER_ROLES, "USER,VENDOR")
                .header(InternalHeaders.USER_PERMISSIONS, "vendors:read")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(APPLY_BODY)
                .exchange()
                .expectStatus().isCreated()
                .expectBody().jsonPath("$.userId").isEqualTo(USER_A);
    }

    @Test
    void blankUserIdIsAnonymous() {
        webTestClient.get().uri("/api/vendors/me")
                .header(InternalHeaders.USER_ID, " ")
                .header(InternalHeaders.USER_ROLES, "USER")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody().jsonPath("$.code").isEqualTo("UNAUTHORIZED");
        verify(vendorService, never()).getMine(any());
    }

    @Test
    void permissionsHeaderDecidesFullDetailView() {
        when(vendorService.getApproved(VENDOR_ID))
                .thenReturn(Mono.just(VendorMapper.toPublic(vendor(VendorStatus.APPROVED))));
        when(vendorModerationService.get(VENDOR_ID))
                .thenReturn(Mono.just(VendorMapper.toDetail(vendor(VendorStatus.APPROVED), List.of())));

        webTestClient.get().uri("/api/vendors/{id}", VENDOR_ID)
                .headers(GatewayHeaders.staff(STAFF_ID))
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.gstin").doesNotExist();
        webTestClient.get().uri("/api/vendors/{id}", VENDOR_ID)
                .headers(GatewayHeaders.staff(STAFF_ID, Permission.VENDORS_READ))
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.gstin").isEqualTo(VendorFixtures.GSTIN);
    }

    @Test
    void internalEndpointsNeedNoToken() {
        when(vendorService.findByUserId(USER_A))
                .thenReturn(Mono.just(new VendorSummaryResponse(VENDOR_ID, USER_A, "Kaveri Handlooms",
                        VendorStatus.APPROVED)));

        webTestClient.get().uri("/internal/vendors/by-user/{id}", USER_A)
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.id").isEqualTo(VENDOR_ID);
    }

    @Test
    void applyValidatesBody() {
        String invalid = APPLY_BODY.replace("29AAKCK4521M1ZQ", "INVALID").replace("+919845012345", "12345");

        webTestClient.post().uri("/api/vendors/apply")
                .headers(GatewayHeaders.user(USER_A))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(invalid)
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath("$.code").isEqualTo("VALIDATION_FAILED")
                .jsonPath("$.errors.length()").isEqualTo(2);
    }

    @Test
    void myProfileWinsOverVendorIdPathEvenWithVendorsRead() {
        when(vendorService.getMine(any())).thenReturn(Mono.error(VendorNotFoundException.forCurrentUser()));

        webTestClient.get().uri("/api/vendors/me")
                .headers(GatewayHeaders.user(USER_A, Permission.VENDORS_READ))
                .exchange()
                .expectStatus().isNotFound()
                .expectBody().jsonPath("$.code").isEqualTo("VENDOR_NOT_FOUND");
        verify(vendorService, never()).getApproved(anyString());
        verify(vendorModerationService, never()).get(anyString());
    }

    @Test
    void updateProfileOfVendorThatIsNotApprovedIsRejectedByService() {
        when(vendorService.updateMine(argThat(user -> USER_A.equals(user.userId())), any()))
                .thenReturn(Mono.error(new VendorNotActiveException(VendorStatus.PENDING)));

        webTestClient.put().uri("/api/vendors/me")
                .headers(GatewayHeaders.user(USER_A))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(UPDATE_BODY)
                .exchange()
                .expectStatus().isForbidden()
                .expectBody().jsonPath("$.code").isEqualTo("VENDOR_NOT_ACTIVE");
    }

    @Test
    void updateProfileOfApprovedVendorSucceeds() {
        when(vendorService.updateMine(any(), any()))
                .thenReturn(Mono.just(VendorMapper.toOwner(vendor(VendorStatus.APPROVED))));

        webTestClient.put().uri("/api/vendors/me")
                .headers(GatewayHeaders.vendor(USER_A, Permission.VENDORS_READ))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(UPDATE_BODY)
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.status").isEqualTo("APPROVED");
    }

    @Test
    void approveRequiresToken() {
        webTestClient.post().uri("/api/vendors/{id}/approve", VENDOR_ID)
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.code").isEqualTo("UNAUTHORIZED");
        verify(vendorModerationService, never()).approve(anyString(), any());
    }

    @Test
    void approveRecordsCallerAsActor() {
        VendorDetailResponse approved = VendorMapper.toDetail(vendor(VendorStatus.APPROVED), List.of());
        when(vendorModerationService.approve(eq(VENDOR_ID), argThat(actor -> STAFF_ID.equals(actor.userId()))))
                .thenReturn(Mono.just(approved));

        webTestClient.post().uri("/api/vendors/{id}/approve", VENDOR_ID)
                .headers(GatewayHeaders.staff(STAFF_ID, Permission.VENDORS_MANAGE))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.status").isEqualTo("APPROVED")
                .jsonPath("$.approvedBy").isEqualTo("admin-1");
    }

    @Test
    void rejectValidatesReason() {
        webTestClient.post().uri("/api/vendors/{id}/reject", VENDOR_ID)
                .headers(GatewayHeaders.admin(STAFF_ID))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"reason\":\"   no  \"}")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void moderationRejectsMalformedId() {
        webTestClient.post().uri("/api/vendors/not-a-uuid/reactivate")
                .headers(GatewayHeaders.admin(STAFF_ID))
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void suspendAndReactivateDelegateToService() {
        VendorDetailResponse suspended = VendorMapper.toDetail(vendor(VendorStatus.SUSPENDED), List.of());
        VendorDetailResponse approved = VendorMapper.toDetail(vendor(VendorStatus.APPROVED), List.of());
        when(vendorModerationService.suspend(eq(VENDOR_ID), eq("Counterfeit complaints"), any()))
                .thenReturn(Mono.just(suspended));
        when(vendorModerationService.reactivate(eq(VENDOR_ID), any())).thenReturn(Mono.just(approved));

        webTestClient.post().uri("/api/vendors/{id}/suspend", VENDOR_ID)
                .headers(GatewayHeaders.admin(STAFF_ID))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(REASON_BODY)
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.status").isEqualTo("SUSPENDED");
        webTestClient.post().uri("/api/vendors/{id}/reactivate", VENDOR_ID)
                .headers(GatewayHeaders.admin(STAFF_ID))
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.status").isEqualTo("APPROVED");
    }

    @Test
    void adminPathsNoLongerExist() {
        webTestClient.get().uri("/api/admin/vendors")
                .headers(GatewayHeaders.admin(STAFF_ID, Permission.VENDORS_READ))
                .exchange()
                .expectStatus().isNotFound();
    }

    @Test
    void internalLookupReturnsSummaryInAnyStatus() {
        when(vendorService.findByUserId(USER_A))
                .thenReturn(Mono.just(new VendorSummaryResponse(VENDOR_ID, USER_A, "Kaveri Handlooms",
                        VendorStatus.SUSPENDED)));

        webTestClient.get().uri("/internal/vendors/by-user/{id}", USER_A)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.status").isEqualTo("SUSPENDED")
                .jsonPath("$.storeName").isEqualTo("Kaveri Handlooms");
    }

    @Test
    void internalLookupOfUserWithoutVendorIsNotFound() {
        when(vendorService.findByUserId(USER_A)).thenReturn(Mono.error(VendorNotFoundException.forUser()));

        webTestClient.get().uri("/internal/vendors/by-user/{id}", USER_A)
                .exchange()
                .expectStatus().isNotFound()
                .expectBody().jsonPath("$.code").isEqualTo("VENDOR_NOT_FOUND");
    }

    @Test
    void internalBatchRejectsMoreThanHundredIds() {
        List<String> ids = IntStream.range(0, 101).mapToObj(index -> VENDOR_ID).toList();

        webTestClient.post().uri("/internal/vendors/batch")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new BatchBody(ids))
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void internalBatchReturnsKnownVendors() {
        when(vendorService.findByIds(List.of(VENDOR_ID)))
                .thenReturn(Flux.just(VendorMapper.toSummary(vendor(VendorStatus.APPROVED))));

        webTestClient.post().uri("/internal/vendors/batch")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new BatchBody(List.of(VENDOR_ID)))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$[0].id").isEqualTo(VENDOR_ID)
                .jsonPath("$[0].status").isEqualTo("APPROVED");
    }

    @Test
    void openApiDocumentIsPublic() {
        webTestClient.get().uri("/v3/api-docs")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.paths['/api/vendors/apply']").exists()
                .jsonPath("$.paths['/api/vendors/{vendorId}/approve']").exists()
                .jsonPath("$.paths['/api/admin/vendors']").doesNotExist();
    }

    private void givenPublicList() {
        VendorDetailResponse approved = VendorMapper.toPublic(vendor(VendorStatus.APPROVED));
        when(vendorService.listApproved(eq("audio"), any()))
                .thenReturn(Mono.just(PageResponse.of(List.of(approved), 0, 20, 1)));
    }

    private static Vendor vendor(VendorStatus status) {
        return VendorFixtures.vendor(VENDOR_ID, USER_A, "Kaveri Handlooms", "kaveri-handlooms", status);
    }

    private record BatchBody(List<String> vendorIds) {
    }
}
