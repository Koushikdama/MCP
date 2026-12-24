package com.shopmcp.order.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.order.dto.request.AcceptReturnRequest;
import com.shopmcp.order.dto.response.CouponResponse;
import com.shopmcp.order.dto.response.PageResponse;
import com.shopmcp.order.entity.CouponType;
import com.shopmcp.order.service.ReturnScope;
import com.shopmcp.order.support.GatewayHeaders;
import com.shopmcp.order.support.TestData;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;

class CustomerFeatureControllersTest extends ControllerTestBase {

    private static final String CODE = "$.code";
    private static final String COUPON = "{\"code\":\"SAVE10\",\"type\":\"PERCENT\",\"value\":10,"
            + "\"expiresAt\":\"2027-01-01T00:00:00Z\"}";

    @Test
    void invalidBodiesAreRejected() {
        Map<String, String> bodies = Map.of(
                "/api/coupons", COUPON.replace("10,", "101,"),
                "/api/coupons/preview", "{\"code\":\"a b\"}",
                "/api/returns", "{\"orderId\":\"x\",\"quantity\":0}",
                "/api/returns/" + TestData.PRODUCT_A + "/reject", "{\"note\":\"no\"}",
                "/api/support/queries", "{\"type\":\"QUERY\",\"subject\":\" \",\"message\":\"m\"}",
                "/api/support/queries/" + TestData.PRODUCT_A + "/messages", "{}",
                "/api/payouts", "{\"vendorId\":\"" + TestData.VENDOR_A + "\"}");

        assertThat(bodies).allSatisfy((path, body) -> post(path, body).expectStatus().isBadRequest()
                .expectBody().jsonPath(CODE).isEqualTo("VALIDATION_FAILED"));
    }

    @Test
    void couponIsCreatedWithDefaults() {
        when(couponService.create(any(), any())).thenReturn(Mono.just(new CouponResponse("SAVE10", null,
                CouponType.PERCENT, BigDecimal.TEN, null, null, null, TestData.NOW, null, 1, true, 0, null, null,
                null)));

        post("/api/coupons", COUPON).expectStatus().isCreated().expectBody().jsonPath(CODE).isEqualTo("SAVE10");
        verify(couponService).create(any(), argThat(request -> request.active() && request.perUserLimit() == 1));
    }

    @Test
    void returnsDefaultToTheCallersOwnAndVendorFilterNeedsScopeAll() {
        when(returnService.list(any(), any(), any(), any(), any()))
                .thenReturn(Mono.just(PageResponse.of(List.of(), 0, 20, 0)));

        get("/api/returns").expectStatus().isOk();
        verify(returnService).list(any(), eq(ReturnScope.MINE), isNull(), isNull(), any());
        get("/api/returns?vendorId=" + TestData.VENDOR_A).expectStatus().isBadRequest();
        get("/api/returns?scope=ALL&vendorId=" + TestData.VENDOR_A).expectStatus().isOk();
        get("/api/returns?scope=NOPE").expectStatus().isBadRequest();
    }

    @Test
    void acceptWorksWithoutABodyAndRestocks() {
        when(returnService.accept(any(), any(), any())).thenReturn(Mono.empty());

        webTestClient.mutateWith(GatewayHeaders.vendor(TestData.VENDOR_A_USER)).post()
                .uri("/api/returns/" + TestData.PRODUCT_A + "/accept").exchange().expectStatus().isOk();
        verify(returnService).accept(any(), eq(TestData.PRODUCT_A), argThat(AcceptReturnRequest::restock));
    }

    @Test
    void everyFeatureNeedsACaller() {
        assertThat(List.of("/api/returns", "/api/support/queries", "/api/payouts", "/api/payouts/balance"))
                .allSatisfy(path -> webTestClient.get().uri(path).exchange().expectStatus().isUnauthorized());
    }

    private WebTestClient.ResponseSpec post(String path, String body) {
        return webTestClient.mutateWith(GatewayHeaders.admin(TestData.ADMIN_ID)).post().uri(path)
                .contentType(MediaType.APPLICATION_JSON).bodyValue(body).exchange();
    }

    private WebTestClient.ResponseSpec get(String path) {
        return webTestClient.mutateWith(GatewayHeaders.customer(TestData.USER_ID)).get().uri(path).exchange();
    }
}
