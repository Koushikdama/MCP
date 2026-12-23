package com.shopmcp.user.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.cloud.firestore.Firestore;
import com.shopmcp.user.config.UserRulesProperties;
import com.shopmcp.user.dto.request.AddressRequest;
import com.shopmcp.user.dto.response.AddressResponse;
import com.shopmcp.user.entity.AddressLabel;
import com.shopmcp.user.exception.AddressLimitReachedException;
import com.shopmcp.user.exception.AddressNotFoundException;
import com.shopmcp.user.repository.AddressRepository;
import com.shopmcp.user.repository.TransactionRunner;
import com.shopmcp.user.repository.UserRepository;
import com.shopmcp.user.support.EmulatorFirestore;
import com.shopmcp.user.support.Users;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

@EnabledIfEnvironmentVariable(named = EmulatorFirestore.EMULATOR_HOST_VARIABLE, matches = ".+")
class AddressOwnershipEmulatorTest {

    private static final String USER_A = "user-a";
    private static final String USER_B = "user-b";
    private static final int ADDRESS_LIMIT = 2;
    private static final int CUSTOM_ROLE_LIMIT = 50;

    private Firestore firestore;
    private AddressService addressService;
    private InternalUserService internalUserService;

    @BeforeEach
    void setUp() {
        firestore = EmulatorFirestore.connect();
        UserRepository userRepository = new UserRepository(firestore);
        AddressRepository addressRepository = new AddressRepository(firestore);
        Clock clock = Clock.fixed(Instant.parse("2026-10-14T11:30:00Z"), ZoneOffset.UTC);
        addressService = new AddressService(addressRepository, userRepository, new TransactionRunner(firestore),
                new UserRulesProperties(ADDRESS_LIMIT, CUSTOM_ROLE_LIMIT), clock);
        internalUserService = new InternalUserService(userRepository, addressRepository);
        StepVerifier.create(Flux.concat(userRepository.create(Users.customer(USER_A)),
                        userRepository.create(Users.customer(USER_B))))
                .verifyComplete();
    }

    @AfterEach
    void tearDown() throws Exception {
        firestore.close();
    }

    @Test
    void userCannotReachAnotherUsersAddress() {
        String addressId = createFor(USER_A, request("Asha Rao", false));

        StepVerifier.create(addressService.list(USER_B)).verifyComplete();
        StepVerifier.create(addressService.update(USER_B, addressId, request("Mallory", false)))
                .expectError(AddressNotFoundException.class)
                .verify();
        StepVerifier.create(addressService.makeDefault(USER_B, addressId))
                .expectError(AddressNotFoundException.class)
                .verify();
        StepVerifier.create(addressService.delete(USER_B, addressId))
                .expectError(AddressNotFoundException.class)
                .verify();
        StepVerifier.create(internalUserService.address(USER_B, addressId))
                .expectError(AddressNotFoundException.class)
                .verify();

        StepVerifier.create(internalUserService.address(USER_A, addressId))
                .assertNext(address -> assertThat(address.fullName()).isEqualTo("Asha Rao"))
                .verifyComplete();
    }

    @Test
    void defaultMovesAndLimitApplies() {
        String firstId = createFor(USER_A, request("First", false));
        StepVerifier.create(addressService.create(USER_A, request("Second", true)))
                .assertNext(second -> assertThat(second.isDefault()).isTrue())
                .verifyComplete();
        StepVerifier.create(addressService.create(USER_A, request("Third", false)))
                .expectError(AddressLimitReachedException.class)
                .verify();
        StepVerifier.create(addressService.list(USER_A).filter(AddressResponse::isDefault)
                        .map(AddressResponse::fullName))
                .expectNext("Second")
                .verifyComplete();
        StepVerifier.create(addressService.makeDefault(USER_A, firstId))
                .assertNext(address -> assertThat(address.isDefault()).isTrue())
                .verifyComplete();
        StepVerifier.create(addressService.list(USER_A).filter(AddressResponse::isDefault).count())
                .expectNext(1L)
                .verifyComplete();
    }

    private String createFor(String userId, AddressRequest request) {
        AtomicReference<String> id = new AtomicReference<>();
        StepVerifier.create(addressService.create(userId, request))
                .assertNext(address -> {
                    assertThat(address.isDefault()).isTrue();
                    id.set(address.id());
                })
                .verifyComplete();
        return id.get();
    }

    private static AddressRequest request(String fullName, boolean isDefault) {
        return new AddressRequest(AddressLabel.HOME, fullName, "+919876543210", "12 MG Road", null, "Bengaluru",
                "Karnataka", "560001", "IN", isDefault);
    }
}
