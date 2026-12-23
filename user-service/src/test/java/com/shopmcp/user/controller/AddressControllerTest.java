package com.shopmcp.user.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import com.shopmcp.user.dto.response.AddressResponse;
import com.shopmcp.user.entity.AddressLabel;
import com.shopmcp.user.exception.AddressLimitReachedException;
import com.shopmcp.user.exception.AddressNotFoundException;
import com.shopmcp.user.support.GatewayUsers;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

class AddressControllerTest extends ControllerTestSupport {

    private static final String ADDRESS_BODY = """
            {"label":"OTHER","fullName":"Lakshmi Rao","phone":"+919845098450","line1":"45 Anna Salai",
             "city":"Chennai","state":"Tamil Nadu","postalCode":"600002","country":"IN","isDefault":false}""";
    private static final Instant NOW = Instant.parse("2026-10-14T10:45:00Z");
    private static final AddressResponse ADDRESS = new AddressResponse("addr-1", AddressLabel.OTHER, "Lakshmi Rao",
            "+919845098450", "45 Anna Salai", null, "Chennai", "Tamil Nadu", "600002", "IN", false, NOW, NOW);

    @Test
    void addressesNeedAuthentication() {
        webTestClient.get().uri("/api/users/me/addresses")
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void listReturnsCallerAddresses() {
        when(addressService.list("user-1")).thenReturn(Flux.just(ADDRESS));

        as(GatewayUsers.user("user-1"))
                .get().uri("/api/users/me/addresses")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$[0].id").isEqualTo("addr-1")
                .jsonPath("$[0].isDefault").isEqualTo(false);
    }

    @Test
    void createReturnsLocation() {
        when(addressService.create(eq("user-1"), any())).thenReturn(Mono.just(ADDRESS));

        as(GatewayUsers.user("user-1"))
                .post().uri("/api/users/me/addresses")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(ADDRESS_BODY)
                .exchange()
                .expectStatus().isCreated()
                .expectHeader().valueEquals(HttpHeaders.LOCATION, "/api/users/me/addresses/addr-1");
    }

    @Test
    void indianPostalCodeMustHaveSixDigits() {
        as(GatewayUsers.user("user-1"))
                .post().uri("/api/users/me/addresses")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(ADDRESS_BODY.replace("600002", "06002"))
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath(PROBLEM_CODE).isEqualTo("VALIDATION_FAILED")
                .jsonPath("$.errors[0].field").isEqualTo("postalCode")
                .jsonPath("$.errors[0].message").isEqualTo("must be a 6-digit PIN code for country IN");
    }

    @Test
    void limitAndOwnershipErrors() {
        when(addressService.create(eq("user-1"), any())).thenReturn(Mono.error(new AddressLimitReachedException(5)));
        as(GatewayUsers.user("user-1"))
                .post().uri("/api/users/me/addresses")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(ADDRESS_BODY)
                .exchange()
                .expectStatus().isEqualTo(409)
                .expectBody().jsonPath(PROBLEM_CODE).isEqualTo("ADDRESS_LIMIT_REACHED");

        when(addressService.makeDefault("user-a", "addr-of-b")).thenReturn(Mono.error(
                new AddressNotFoundException("addr-of-b")));
        as(GatewayUsers.user("user-a"))
                .patch().uri("/api/users/me/addresses/addr-of-b/default")
                .exchange()
                .expectStatus().isNotFound()
                .expectBody().jsonPath(PROBLEM_CODE).isEqualTo("ADDRESS_NOT_FOUND");
    }

    @Test
    void deleteReturnsNoContent() {
        when(addressService.delete("user-1", "addr-1")).thenReturn(Mono.empty());

        as(GatewayUsers.user("user-1"))
                .delete().uri("/api/users/me/addresses/addr-1")
                .exchange()
                .expectStatus().isNoContent();
    }
}
