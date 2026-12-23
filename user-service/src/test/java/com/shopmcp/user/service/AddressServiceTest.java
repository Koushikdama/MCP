package com.shopmcp.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.user.config.UserRulesProperties;
import com.shopmcp.user.dto.request.AddressRequest;
import com.shopmcp.user.entity.Address;
import com.shopmcp.user.entity.AddressLabel;
import com.shopmcp.user.entity.User;
import com.shopmcp.user.exception.AddressLimitReachedException;
import com.shopmcp.user.exception.AddressNotFoundException;
import com.shopmcp.user.repository.AddressRepository;
import com.shopmcp.user.repository.TransactionRunner;
import com.shopmcp.user.repository.Tx;
import com.shopmcp.user.repository.UserRepository;
import com.shopmcp.user.support.Transactions;
import com.shopmcp.user.support.Users;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
class AddressServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-14T10:45:00Z");
    private static final String USER_ID = "user-1";

    @Mock
    private AddressRepository addressRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private TransactionRunner transactionRunner;

    private Tx tx;
    private AddressService service;

    @BeforeEach
    void setUp() {
        tx = Transactions.passThrough(transactionRunner);
        service = new AddressService(addressRepository, userRepository, transactionRunner,
                new UserRulesProperties(5, 50), Clock.fixed(NOW, ZoneOffset.UTC));
        when(userRepository.findById(tx, USER_ID)).thenReturn(Mono.just(Users.customer(USER_ID)));
    }

    @Test
    void firstAddressBecomesDefaultEvenWhenNotRequested() {
        when(addressRepository.findAllByUserId(tx, USER_ID)).thenReturn(Mono.just(List.of()));

        StepVerifier.create(service.create(USER_ID, request(false)))
                .assertNext(response -> {
                    assertThat(response.isDefault()).isTrue();
                    assertThat(response.country()).isEqualTo("IN");
                    assertThat(response.label()).isEqualTo(AddressLabel.HOME);
                })
                .verifyComplete();
        ArgumentCaptor<User> user = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(eq(tx), user.capture());
        assertThat(user.getValue().addressCount()).isEqualTo(1);
    }

    @Test
    void sixthAddressIsRefused() {
        List<Address> five = IntStream.range(0, 5).mapToObj(index -> address("a" + index, index == 0, index)).toList();
        when(addressRepository.findAllByUserId(tx, USER_ID)).thenReturn(Mono.just(five));

        StepVerifier.create(service.create(USER_ID, request(false)))
                .expectError(AddressLimitReachedException.class)
                .verify();
        verify(addressRepository, never()).save(any(), any());
    }

    @Test
    void newDefaultClearsThePreviousOne() {
        when(addressRepository.findAllByUserId(tx, USER_ID)).thenReturn(Mono.just(List.of(address("a0", true, 0))));

        StepVerifier.create(service.create(USER_ID, request(true)))
                .assertNext(response -> assertThat(response.isDefault()).isTrue())
                .verifyComplete();
        ArgumentCaptor<Address> saved = ArgumentCaptor.forClass(Address.class);
        verify(addressRepository, times(2)).save(eq(tx), saved.capture());
        assertThat(saved.getAllValues()).filteredOn(Address::defaultAddress).hasSize(1);
        assertThat(saved.getAllValues().getFirst().id()).isEqualTo("a0");
        assertThat(saved.getAllValues().getFirst().defaultAddress()).isFalse();
    }

    @Test
    void deletingDefaultPromotesMostRecentRemaining() {
        when(addressRepository.findAllByUserId(tx, USER_ID)).thenReturn(Mono.just(List.of(
                address("a0", true, 0), address("a1", false, 1), address("a2", false, 2))));

        StepVerifier.create(service.delete(USER_ID, "a0")).verifyComplete();
        ArgumentCaptor<Address> promoted = ArgumentCaptor.forClass(Address.class);
        verify(addressRepository).save(eq(tx), promoted.capture());
        assertThat(promoted.getValue().id()).isEqualTo("a2");
        assertThat(promoted.getValue().defaultAddress()).isTrue();
    }

    @Test
    void addressOfAnotherUserIsNotFound() {
        when(addressRepository.findAllByUserId(tx, USER_ID)).thenReturn(Mono.just(List.of(address("a0", true, 0))));

        StepVerifier.create(service.makeDefault(USER_ID, "someone-elses"))
                .expectError(AddressNotFoundException.class)
                .verify();
    }

    private static AddressRequest request(boolean isDefault) {
        return new AddressRequest(null, "Asha Rao", "+919876543210", "12 MG Road", null, "Bengaluru", "Karnataka",
                "560001", null, isDefault);
    }

    private static Address address(String id, boolean defaultAddress, int ageRank) {
        Instant created = NOW.minusSeconds(3_600L * (10 - ageRank));
        return new Address(id, USER_ID, AddressLabel.HOME, "Asha Rao", "+919876543210", "12 MG Road", null,
                "Bengaluru", "Karnataka", "560001", "IN", defaultAddress, created, created);
    }
}
