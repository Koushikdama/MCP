package com.shopmcp.order.client;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.http.Fault;
import com.shopmcp.order.client.dto.NotificationRequestDto;
import com.shopmcp.order.exception.AddressNotFoundException;
import com.shopmcp.order.exception.DownstreamTimeoutException;
import com.shopmcp.order.exception.DownstreamUnavailableException;
import com.shopmcp.order.exception.VendorNotActiveException;
import com.shopmcp.order.service.StoreContextService;
import com.shopmcp.order.support.TestData;
import java.util.List;
import org.junit.jupiter.api.Test;
import reactor.test.StepVerifier;

class ReadClientsTest extends WireMockClientTest {

    private static final String CART = "/internal/carts/" + TestData.USER_ID;
    private static final String ADDRESS = "/internal/users/" + TestData.USER_ID + "/addresses/"
            + TestData.ADDRESS_ID;
    private static final String PRODUCTS = "/internal/products/batch";
    private static final String VENDOR = "/internal/vendors/by-user/" + TestData.VENDOR_A_USER;
    private static final String NOTIFICATIONS = "/internal/notifications";

    @Test
    void readsTheCart() {
        SERVER.stubFor(get(urlEqualTo(CART)).willReturn(json("""
                {"userId":"%s","items":[{"productId":"%s","quantity":2,"addedAt":"2026-10-14T09:00:00Z"}]}
                """.formatted(TestData.USER_ID, TestData.PRODUCT_A))));

        StepVerifier.create(new CartClient(factory, urls, guard, properties).getCart(TestData.USER_ID))
                .assertNext(cart -> assertThat(cart.items()).singleElement()
                        .satisfies(line -> assertThat(line.quantity()).isEqualTo(2)))
                .verifyComplete();
    }

    @Test
    void cartWithoutItemsIsEmpty() {
        SERVER.stubFor(get(urlEqualTo(CART)).willReturn(json("{\"userId\":\"" + TestData.USER_ID + "\"}")));

        StepVerifier.create(new CartClient(factory, urls, guard, properties).getCart(TestData.USER_ID))
                .assertNext(cart -> assertThat(cart.isEmpty()).isTrue())
                .verifyComplete();
    }

    @Test
    void cartReadIsRetriedThenUnavailable() {
        SERVER.stubFor(get(urlEqualTo(CART)).willReturn(status(503)));

        StepVerifier.create(new CartClient(factory, urls, guard, properties).getCart(TestData.USER_ID))
                .expectError(DownstreamUnavailableException.class)
                .verify();
        SERVER.verify(3, getRequestedFor(urlEqualTo(CART)));
    }

    @Test
    void cartServerErrorIsUnavailable() {
        SERVER.stubFor(get(urlEqualTo(CART)).willReturn(status(500)));

        StepVerifier.create(new CartClient(factory, urls, guard, properties).getCart(TestData.USER_ID))
                .expectError(DownstreamUnavailableException.class)
                .verify();
    }

    @Test
    void slowCartTimesOut() {
        SERVER.stubFor(get(urlEqualTo(CART)).willReturn(json("{}").withFixedDelay(1500)));

        StepVerifier.create(new CartClient(factory, urls, guard, properties).getCart(TestData.USER_ID))
                .expectError(DownstreamTimeoutException.class)
                .verify();
    }

    @Test
    void clearCartIsNotRetried() {
        SERVER.stubFor(delete(urlEqualTo(CART)).willReturn(status(503)));

        StepVerifier.create(new CartClient(factory, urls, guard, properties).clearCart(TestData.USER_ID))
                .expectError(DownstreamUnavailableException.class)
                .verify();
        SERVER.verify(1, deleteRequestedFor(urlEqualTo(CART)));
    }

    @Test
    void clearsTheCart() {
        SERVER.stubFor(delete(urlEqualTo(CART)).willReturn(status(204)));

        StepVerifier.create(new CartClient(factory, urls, guard, properties).clearCart(TestData.USER_ID))
                .verifyComplete();
    }

    @Test
    void readsTheAddress() {
        SERVER.stubFor(get(urlEqualTo(ADDRESS)).willReturn(json("""
                {"id":"%s","fullName":"Asha Rao","phone":"+919876543210","line1":"12 MG Road","line2":null,
                 "city":"Bengaluru","state":"Karnataka","postalCode":"560001","country":"IN"}
                """.formatted(TestData.ADDRESS_ID))));

        StepVerifier.create(new UserClient(factory, urls, guard, properties)
                        .getAddress(TestData.USER_ID, TestData.ADDRESS_ID))
                .assertNext(address -> assertThat(address.city()).isEqualTo("Bengaluru"))
                .verifyComplete();
    }

    @Test
    void unknownAddressIsNotFound() {
        SERVER.stubFor(get(urlEqualTo(ADDRESS)).willReturn(problem(404, "ADDRESS_NOT_FOUND")));

        StepVerifier.create(new UserClient(factory, urls, guard, properties)
                        .getAddress(TestData.USER_ID, TestData.ADDRESS_ID))
                .expectError(AddressNotFoundException.class)
                .verify();
        SERVER.verify(1, getRequestedFor(urlEqualTo(ADDRESS)));
    }

    @Test
    void userServiceOutageIsUnavailable() {
        SERVER.stubFor(get(urlEqualTo(ADDRESS)).willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));

        StepVerifier.create(new UserClient(factory, urls, guard, properties)
                        .getAddress(TestData.USER_ID, TestData.ADDRESS_ID))
                .expectError(DownstreamUnavailableException.class)
                .verify();
        SERVER.verify(3, getRequestedFor(urlEqualTo(ADDRESS)));
    }

    @Test
    void readsProductsInOneBatch() {
        SERVER.stubFor(post(urlEqualTo(PRODUCTS)).willReturn(json("""
                [{"id":"%s","vendorId":"%s","sku":"ACME-EB-141","name":"boAt Airdopes 141","price":1299.00,
                  "currency":"INR","status":"ACTIVE","purchasable":true,"primaryImageUrl":null}]
                """.formatted(TestData.PRODUCT_A, TestData.VENDOR_A))));

        StepVerifier.create(new ProductClient(factory, urls, guard, properties)
                        .findByIds(List.of(TestData.PRODUCT_A, TestData.PRODUCT_B)))
                .assertNext(products -> assertThat(products).singleElement()
                        .satisfies(product -> assertThat(product.purchasable()).isTrue()))
                .verifyComplete();
        SERVER.verify(postRequestedFor(urlEqualTo(PRODUCTS)).withRequestBody(equalToJson(
                "{\"productIds\":[\"" + TestData.PRODUCT_A + "\",\"" + TestData.PRODUCT_B + "\"]}")));
    }

    @Test
    void noProductsSkipsTheCall() {
        StepVerifier.create(new ProductClient(factory, urls, guard, properties).findByIds(List.of()))
                .assertNext(products -> assertThat(products).isEmpty())
                .verifyComplete();
        SERVER.verify(0, postRequestedFor(urlEqualTo(PRODUCTS)));
    }

    @Test
    void productServerErrorIsUnavailable() {
        SERVER.stubFor(post(urlEqualTo(PRODUCTS)).willReturn(status(500)));

        StepVerifier.create(new ProductClient(factory, urls, guard, properties).findByIds(List.of(TestData.PRODUCT_A)))
                .expectError(DownstreamUnavailableException.class)
                .verify();
    }

    @Test
    void approvedVendorIsResolvedAndCached() {
        SERVER.stubFor(get(urlEqualTo(VENDOR)).willReturn(json(vendor("APPROVED"))));
        StoreContextService stores = new StoreContextService(new VendorClient(factory, urls, guard, properties),
                properties);

        StepVerifier.create(stores.requireOwnStoreId(TestData.VENDOR_A_USER))
                .expectNext(TestData.VENDOR_A)
                .verifyComplete();
        StepVerifier.create(stores.requireOwnStoreId(TestData.VENDOR_A_USER))
                .expectNext(TestData.VENDOR_A)
                .verifyComplete();
        SERVER.verify(1, getRequestedFor(urlEqualTo(VENDOR)));
    }

    @Test
    void suspendedVendorIsNotActive() {
        SERVER.stubFor(get(urlEqualTo(VENDOR)).willReturn(json(vendor("SUSPENDED"))));
        StoreContextService stores = new StoreContextService(new VendorClient(factory, urls, guard, properties),
                properties);

        StepVerifier.create(stores.requireOwnStoreId(TestData.VENDOR_A_USER))
                .expectError(VendorNotActiveException.class)
                .verify();
    }

    @Test
    void unknownVendorIsNotActive() {
        SERVER.stubFor(get(urlEqualTo(VENDOR)).willReturn(problem(404, "VENDOR_NOT_FOUND")));

        StepVerifier.create(new VendorClient(factory, urls, guard, properties).findByUserId(TestData.VENDOR_A_USER))
                .expectError(VendorNotActiveException.class)
                .verify();
    }

    @Test
    void vendorServiceErrorIsUnavailable() {
        SERVER.stubFor(get(urlEqualTo(VENDOR)).willReturn(status(500)));

        StepVerifier.create(new VendorClient(factory, urls, guard, properties).findByUserId(TestData.VENDOR_A_USER))
                .expectError(DownstreamUnavailableException.class)
                .verify();
    }

    @Test
    void sendsANotification() {
        SERVER.stubFor(post(urlEqualTo(NOTIFICATIONS)).willReturn(json(201, "{}")));
        NotificationRequestDto request = new NotificationRequestDto("USER", TestData.USER_ID, "ORDER_PLACED",
                "Order placed", "Your order was placed.", List.of("IN_APP", "EMAIL"), "ORDER", TestData.PRODUCT_A);

        StepVerifier.create(new NotificationClient(factory, urls, guard, properties).send(request))
                .verifyComplete();
        SERVER.verify(postRequestedFor(urlEqualTo(NOTIFICATIONS)).withRequestBody(equalToJson("""
                {"recipientType":"USER","recipientId":"%s","type":"ORDER_PLACED","channels":["IN_APP","EMAIL"],
                 "referenceType":"ORDER"}
                """.formatted(TestData.USER_ID), true, true)));
    }

    @Test
    void notificationOutageIsUnavailable() {
        SERVER.stubFor(post(urlEqualTo(NOTIFICATIONS)).willReturn(status(503)));
        NotificationRequestDto request = new NotificationRequestDto("USER", TestData.USER_ID, "ORDER_PLACED",
                "Order placed", "Your order was placed.", List.of("IN_APP"), "ORDER", TestData.PRODUCT_A);

        StepVerifier.create(new NotificationClient(factory, urls, guard, properties).send(request))
                .expectError(DownstreamUnavailableException.class)
                .verify();
        SERVER.verify(1, postRequestedFor(urlEqualTo(NOTIFICATIONS)));
    }

    private static String vendor(String status) {
        return """
                {"id":"%s","userId":"%s","storeName":"Acme Audio","status":"%s"}
                """.formatted(TestData.VENDOR_A, TestData.VENDOR_A_USER, status);
    }
}
