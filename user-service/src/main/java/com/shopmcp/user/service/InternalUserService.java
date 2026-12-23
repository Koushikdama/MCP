package com.shopmcp.user.service;

import com.shopmcp.user.dto.response.InternalAddressResponse;
import com.shopmcp.user.dto.response.UserSummaryResponse;
import com.shopmcp.user.exception.AddressNotFoundException;
import com.shopmcp.user.exception.UserNotFoundException;
import com.shopmcp.user.mapper.AddressMapper;
import com.shopmcp.user.mapper.UserMapper;
import com.shopmcp.user.repository.AddressRepository;
import com.shopmcp.user.repository.UserRepository;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Service
public class InternalUserService {

    private final UserRepository userRepository;
    private final AddressRepository addressRepository;

    public InternalUserService(UserRepository userRepository, AddressRepository addressRepository) {
        this.userRepository = userRepository;
        this.addressRepository = addressRepository;
    }

    public Mono<UserSummaryResponse> summary(String userId) {
        return userRepository.findById(userId)
                .switchIfEmpty(Mono.error(() -> new UserNotFoundException(userId)))
                .map(UserMapper::toSummary);
    }

    public Mono<InternalAddressResponse> address(String userId, String addressId) {
        return addressRepository.findByIdAndUserId(addressId, userId)
                .switchIfEmpty(Mono.error(() -> new AddressNotFoundException(addressId)))
                .map(AddressMapper::toInternal);
    }

    public Flux<UserSummaryResponse> activeAdmins() {
        return userRepository.findActiveAdmins().map(UserMapper::toSummary);
    }
}
