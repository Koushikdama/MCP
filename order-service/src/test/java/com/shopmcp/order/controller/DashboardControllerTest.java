package com.shopmcp.order.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.order.dto.response.PageResponse;
import com.shopmcp.order.entity.OrderStatus;
import com.shopmcp.order.exception.VendorNotActiveException;
import com.shopmcp.order.support.GatewayHeaders;
import com.shopmcp.order.support.TestData;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;

class DashboardControllerTest extends ControllerTestBase {

    private static final String SEARCH = "/api/dashboard/search";
    private static final String CODE = "$.code";

    @Test
    void storeDashboardNeedsAnApprovedStore() {
        when(dashboardService.store(any(), isNull(), isNull())).thenReturn(Mono.error(new VendorNotActiveException()));

        webTestClient.mutateWith(GatewayHeaders.vendor(TestData.VENDOR_A_USER)).get().uri("/api/dashboard/store")
                .exchange()
                .expectStatus().isForbidden()
                .expectBody().jsonPath(CODE).isEqualTo("VENDOR_NOT_ACTIVE");
    }

    @Test
    void malformedPeriodIsRejected() {
        webTestClient.mutateWith(GatewayHeaders.admin(TestData.ADMIN_ID)).get()
                .uri("/api/dashboard/platform?from=yesterday")
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath(CODE).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void userSearchPassesFiltersAndPaging() {
        when(userClient.search(any())).thenReturn(Mono.just(PageResponse.of(
                List.of(Map.<String, Object>of("email", "asha@example.com")), 1, 5, 6)));

        search("{\"type\":\"USERS\",\"q\":\"asha\",\"role\":\"USER\",\"status\":\"ACTIVE\",\"page\":1,\"size\":5}",
                "users:read")
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.content[0].email").isEqualTo("asha@example.com")
                .jsonPath("$.totalElements").isEqualTo(6);
        verify(userClient).search(argThat(query -> "asha".equals(query.search()) && "USER".equals(query.role())
                && query.page() == 1 && query.size() == 5));
    }

    @Test
    void orderSearchUsesOrderFilters() {
        when(queryService.search(any(), any(), any())).thenReturn(Mono.just(PageResponse.of(List.of(), 0, 20, 0)));

        search("{\"type\":\"ORDERS\",\"status\":\"CONFIRMED\",\"from\":\"2026-12-01T00:00:00Z\"}", "orders:read")
                .expectStatus().isOk();
        verify(queryService).search(argThat(filter -> filter.status() == OrderStatus.CONFIRMED
                && filter.from() != null), any(), any());
    }

    @Test
    void eachTypeNeedsItsOwnReadPermission() {
        search("{\"type\":\"USERS\"}", "orders:read").expectStatus().isForbidden()
                .expectBody().jsonPath(CODE).isEqualTo("FORBIDDEN");
        search("{\"type\":\"VENDORS\"}", "users:read").expectStatus().isForbidden();
        search("{\"type\":\"ORDERS\"}", "users:read").expectStatus().isForbidden();
        verify(userClient, never()).search(any());
    }

    @Test
    void unusableFiltersAreRejected() {
        List<String> bodies = List.of("{}", "{\"type\":\"ORDERS\",\"q\":\"x\"}",
                "{\"type\":\"USERS\",\"status\":\"NOPE\"}", "{\"type\":\"VENDORS\",\"role\":\"USER\"}",
                "{\"type\":\"USERS\",\"size\":101}",
                "{\"type\":\"USERS\",\"from\":\"2026-12-02T00:00:00Z\",\"to\":\"2026-12-01T00:00:00Z\"}");

        assertThat(bodies).allSatisfy(body -> search(body, "orders:read", "users:read", "vendors:read")
                .expectStatus().isBadRequest()
                .expectBody().jsonPath(CODE).isEqualTo("VALIDATION_FAILED"));
    }

    private WebTestClient.ResponseSpec search(String body, String... permissions) {
        return webTestClient.mutateWith(GatewayHeaders.admin(TestData.ADMIN_ID)).post().uri(SEARCH)
                .headers(GatewayHeaders.permissions(permissions))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }
}
