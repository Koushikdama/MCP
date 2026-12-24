package com.shopmcp.order.client;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.shopmcp.order.client.dto.ReservationItemDto;
import com.shopmcp.order.client.dto.ReservationRequest;
import com.shopmcp.order.client.dto.StockReturnRequest;
import com.shopmcp.order.exception.DownstreamTimeoutException;
import com.shopmcp.order.exception.DownstreamUnavailableException;
import com.shopmcp.order.exception.ReservationNotActiveException;
import com.shopmcp.order.exception.StockReturnRejectedException;
import com.shopmcp.order.exception.StockUnavailableException;
import com.shopmcp.order.support.TestData;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import reactor.test.StepVerifier;

class InventoryClientTest extends WireMockClientTest {

    private static final String ORDER_ID = "7c1f3a5e-2b4d-4e6f-8a0b-1c2d3e4f5a6b";
    private static final String RESERVATIONS = "/internal/inventory/reservations";
    private static final String COMMIT = RESERVATIONS + "/" + TestData.RESERVATION_ID + "/commit";
    private static final String RELEASE = RESERVATIONS + "/" + TestData.RESERVATION_ID + "/release";
    private static final String RETURNS = "/internal/inventory/returns";
    private static final String RESERVATION = """
            {"reservationId":"%s","orderId":"%s","status":"ACTIVE","expiresAt":"2026-10-14T10:30:30Z",
             "items":[{"productId":"%s","quantity":1}]}
            """.formatted(TestData.RESERVATION_ID, ORDER_ID, TestData.PRODUCT_A);
    private static final ReservationRequest REQUEST = new ReservationRequest(ORDER_ID,
            List.of(new ReservationItemDto(TestData.PRODUCT_A, 1)), 15);

    private InventoryClient client;

    @BeforeEach
    void setUp() {
        client = new InventoryClient(factory, urls, guard, properties);
    }

    @Test
    void reservesStock() {
        SERVER.stubFor(post(urlEqualTo(RESERVATIONS)).willReturn(json(201, RESERVATION)));

        StepVerifier.create(client.reserve(REQUEST))
                .assertNext(reservation -> {
                    assertThat(reservation.reservationId()).isEqualTo(TestData.RESERVATION_ID);
                    assertThat(reservation.status()).isEqualTo("ACTIVE");
                })
                .verifyComplete();

        SERVER.verify(postRequestedFor(urlEqualTo(RESERVATIONS))
                .withRequestBody(equalToJson("""
                        {"orderId":"%s","items":[{"productId":"%s","quantity":1}],"ttlMinutes":15}
                        """.formatted(ORDER_ID, TestData.PRODUCT_A))));
    }

    @Test
    void conflictCarriesTheUnavailableItems() {
        SERVER.stubFor(post(urlEqualTo(RESERVATIONS)).willReturn(json(409, """
                {"code":"INSUFFICIENT_STOCK","unavailableItems":[{"productId":"%s","requested":3,"available":1}]}
                """.formatted(TestData.PRODUCT_A))));

        StepVerifier.create(client.reserve(REQUEST))
                .expectErrorSatisfies(error -> {
                    assertThat(error).isInstanceOf(StockUnavailableException.class);
                    assertThat(((StockUnavailableException) error).unavailableItems())
                            .singleElement()
                            .satisfies(item -> assertThat(item.available()).isEqualTo(1));
                })
                .verify();
        SERVER.verify(1, postRequestedFor(urlEqualTo(RESERVATIONS)));
    }

    @Test
    void reserveRetriesOnceAfterATransientFailure() {
        SERVER.stubFor(post(urlEqualTo(RESERVATIONS)).inScenario("flaky")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(status(503))
                .willSetStateTo("recovered"));
        SERVER.stubFor(post(urlEqualTo(RESERVATIONS)).inScenario("flaky")
                .whenScenarioStateIs("recovered")
                .willReturn(json(201, RESERVATION)));

        StepVerifier.create(client.reserve(REQUEST))
                .expectNextCount(1)
                .verifyComplete();
        SERVER.verify(2, postRequestedFor(urlEqualTo(RESERVATIONS)));
    }

    @Test
    void reserveGivesUpAfterOneRetry() {
        SERVER.stubFor(post(urlEqualTo(RESERVATIONS)).willReturn(status(503)));

        StepVerifier.create(client.reserve(REQUEST))
                .expectError(DownstreamUnavailableException.class)
                .verify();
        SERVER.verify(2, postRequestedFor(urlEqualTo(RESERVATIONS)));
    }

    @Test
    void serverErrorIsUnavailable() {
        SERVER.stubFor(post(urlEqualTo(RESERVATIONS)).willReturn(problem(500, "INTERNAL_ERROR")));

        StepVerifier.create(client.reserve(REQUEST))
                .expectError(DownstreamUnavailableException.class)
                .verify();
    }

    @Test
    void slowReserveTimesOut() {
        SERVER.stubFor(post(urlEqualTo(RESERVATIONS)).willReturn(json(201, RESERVATION).withFixedDelay(1500)));

        StepVerifier.create(client.reserve(REQUEST))
                .expectError(DownstreamTimeoutException.class)
                .verify();
    }

    @Test
    void commitOfInactiveReservationIsReported() {
        SERVER.stubFor(post(urlEqualTo(COMMIT)).willReturn(problem(409, "RESERVATION_NOT_ACTIVE")));

        StepVerifier.create(client.commit(TestData.RESERVATION_ID))
                .expectError(ReservationNotActiveException.class)
                .verify();
    }

    @Test
    void commitOfUnknownReservationIsReported() {
        SERVER.stubFor(post(urlEqualTo(COMMIT)).willReturn(problem(404, "RESERVATION_NOT_FOUND")));

        StepVerifier.create(client.commit(TestData.RESERVATION_ID))
                .expectError(ReservationNotActiveException.class)
                .verify();
    }

    @Test
    void commitIsRetriedOnConnectionReset() {
        SERVER.stubFor(post(urlEqualTo(COMMIT)).inScenario("reset")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER))
                .willSetStateTo("ok"));
        SERVER.stubFor(post(urlEqualTo(COMMIT)).inScenario("reset")
                .whenScenarioStateIs("ok")
                .willReturn(json(RESERVATION.replace("ACTIVE", "COMMITTED"))));

        StepVerifier.create(client.commit(TestData.RESERVATION_ID))
                .assertNext(reservation -> assertThat(reservation.status()).isEqualTo("COMMITTED"))
                .verifyComplete();
    }

    @Test
    void releaseTreatsUnknownReservationAsReleased() {
        SERVER.stubFor(post(urlEqualTo(RELEASE)).willReturn(problem(404, "RESERVATION_NOT_FOUND")));

        StepVerifier.create(client.release(TestData.RESERVATION_ID)).verifyComplete();
    }

    @Test
    void releaseOfCommittedReservationIsAConflict() {
        SERVER.stubFor(post(urlEqualTo(RELEASE)).willReturn(problem(409, "RESERVATION_NOT_ACTIVE")));

        StepVerifier.create(client.release(TestData.RESERVATION_ID))
                .expectError(ReservationNotActiveException.class)
                .verify();
    }

    @Test
    void releaseServerErrorIsUnavailable() {
        SERVER.stubFor(post(urlEqualTo(RELEASE)).willReturn(status(500)));

        StepVerifier.create(client.release(TestData.RESERVATION_ID))
                .expectError(DownstreamUnavailableException.class)
                .verify();
    }

    @Test
    void releaseSucceeds() {
        SERVER.stubFor(post(urlEqualTo(RELEASE)).willReturn(json(RESERVATION.replace("ACTIVE", "RELEASED"))));

        StepVerifier.create(client.release(TestData.RESERVATION_ID)).verifyComplete();
    }

    @Test
    void rejectedReturnKeepsTheDownstreamCode() {
        SERVER.stubFor(post(urlEqualTo(RETURNS)).willReturn(problem(409, "STOCK_ALREADY_RETURNED")));

        StepVerifier.create(client.returnStock(new StockReturnRequest(ORDER_ID, null,
                        List.of(new ReservationItemDto(TestData.PRODUCT_A, 1)))))
                .expectErrorSatisfies(error -> {
                    assertThat(error).isInstanceOf(StockReturnRejectedException.class);
                    StockReturnRejectedException rejected = (StockReturnRejectedException) error;
                    assertThat(rejected.getCode()).isEqualTo("STOCK_ALREADY_RETURNED");
                    assertThat(rejected.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                })
                .verify();
    }

    @Test
    void returnsStock() {
        SERVER.stubFor(post(urlEqualTo(RETURNS)).willReturn(json("{\"orderId\":\"" + ORDER_ID
                + "\",\"returnedItems\":1}")));

        StepVerifier.create(client.returnStock(new StockReturnRequest(ORDER_ID, null,
                        List.of(new ReservationItemDto(TestData.PRODUCT_A, 1)))))
                .assertNext(result -> assertThat(result.returnedItems()).isEqualTo(1))
                .verifyComplete();
    }
}
