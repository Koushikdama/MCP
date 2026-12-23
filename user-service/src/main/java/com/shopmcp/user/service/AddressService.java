package com.shopmcp.user.service;

import com.shopmcp.user.config.UserRulesProperties;
import com.shopmcp.user.dto.request.AddressRequest;
import com.shopmcp.user.dto.response.AddressResponse;
import com.shopmcp.user.entity.Address;
import com.shopmcp.user.entity.User;
import com.shopmcp.user.exception.AddressLimitReachedException;
import com.shopmcp.user.exception.AddressNotFoundException;
import com.shopmcp.user.exception.UserNotFoundException;
import com.shopmcp.user.mapper.AddressMapper;
import com.shopmcp.user.repository.AddressRepository;
import com.shopmcp.user.repository.TransactionRunner;
import com.shopmcp.user.repository.Tx;
import com.shopmcp.user.repository.UserRepository;
import com.shopmcp.user.util.Ids;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Service
public class AddressService {

    private final AddressRepository addressRepository;
    private final UserRepository userRepository;
    private final TransactionRunner transactionRunner;
    private final UserRulesProperties rules;
    private final Clock clock;

    public AddressService(AddressRepository addressRepository, UserRepository userRepository,
                          TransactionRunner transactionRunner, UserRulesProperties rules, Clock clock) {
        this.addressRepository = addressRepository;
        this.userRepository = userRepository;
        this.transactionRunner = transactionRunner;
        this.rules = rules;
        this.clock = clock;
    }

    public Flux<AddressResponse> list(String userId) {
        return addressRepository.findAllByUserId(userId).map(AddressMapper::toResponse);
    }

    public Mono<AddressResponse> create(String userId, AddressRequest request) {
        return inUserTransaction(userId, book -> {
            if (book.addresses().size() >= rules.maxAddressesPerUser()) {
                return Mono.error(new AddressLimitReachedException(rules.maxAddressesPerUser()));
            }
            Instant now = clock.instant();
            boolean makeDefault = book.addresses().isEmpty() || request.wantsDefault();
            if (makeDefault) {
                clearDefaults(book, now);
            }
            Address created = AddressMapper.newAddress(Ids.newId(), userId, request, makeDefault, now);
            addressRepository.save(book.tx(), created);
            userRepository.save(book.tx(), book.user().withAddressCount(book.addresses().size() + 1));
            return Mono.just(created);
        }).map(AddressMapper::toResponse);
    }

    public Mono<AddressResponse> update(String userId, String addressId, AddressRequest request) {
        return inUserTransaction(userId, book -> book.find(addressId).map(address -> {
            Instant now = clock.instant();
            boolean becomesDefault = !address.defaultAddress() && request.wantsDefault();
            if (becomesDefault) {
                clearDefaults(book, now);
            }
            Address updated = AddressMapper.apply(address, request, address.defaultAddress() || becomesDefault, now);
            addressRepository.save(book.tx(), updated);
            userRepository.save(book.tx(), book.user());
            return updated;
        })).map(AddressMapper::toResponse);
    }

    public Mono<Void> delete(String userId, String addressId) {
        return inUserTransaction(userId, book -> book.find(addressId).map(address -> {
            addressRepository.delete(book.tx(), address);
            List<Address> remaining = book.addresses().stream()
                    .filter(other -> !other.id().equals(address.id()))
                    .toList();
            if (address.defaultAddress()) {
                remaining.stream()
                        .max(Comparator.comparing(Address::createdAt))
                        .ifPresent(next -> addressRepository.save(book.tx(), next.withDefault(true, clock.instant())));
            }
            userRepository.save(book.tx(), book.user().withAddressCount(remaining.size()));
            return address;
        })).then();
    }

    public Mono<AddressResponse> makeDefault(String userId, String addressId) {
        return inUserTransaction(userId, book -> book.find(addressId).map(address -> {
            if (address.defaultAddress()) {
                return address;
            }
            Instant now = clock.instant();
            clearDefaults(book, now);
            Address promoted = address.withDefault(true, now);
            addressRepository.save(book.tx(), promoted);
            userRepository.save(book.tx(), book.user());
            return promoted;
        })).map(AddressMapper::toResponse);
    }

    private void clearDefaults(AddressBook book, Instant now) {
        book.addresses().stream()
                .filter(Address::defaultAddress)
                .forEach(current -> addressRepository.save(book.tx(), current.withDefault(false, now)));
    }

    private Mono<Address> inUserTransaction(String userId, Function<AddressBook, Mono<Address>> body) {
        return transactionRunner.run(tx -> userRepository.findById(tx, userId)
                .switchIfEmpty(Mono.error(() -> new UserNotFoundException(userId)))
                .flatMap(user -> addressRepository.findAllByUserId(tx, userId)
                        .flatMap(addresses -> body.apply(new AddressBook(tx, user, addresses)))));
    }

    private record AddressBook(Tx tx, User user, List<Address> addresses) {

        Mono<Address> find(String addressId) {
            return Mono.justOrEmpty(addresses.stream().filter(address -> address.id().equals(addressId)).findFirst())
                    .switchIfEmpty(Mono.error(() -> new AddressNotFoundException(addressId)));
        }
    }
}
