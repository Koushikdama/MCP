package com.shopmcp.user.mapper;

import com.shopmcp.user.dto.request.AddressRequest;
import com.shopmcp.user.dto.response.AddressResponse;
import com.shopmcp.user.dto.response.InternalAddressResponse;
import com.shopmcp.user.entity.Address;
import java.time.Instant;

public final class AddressMapper {

    private AddressMapper() {
    }

    public static Address newAddress(String id, String userId, AddressRequest request, boolean defaultAddress,
                                     Instant now) {
        return new Address(id, userId, request.label(), request.fullName(), request.phone(), request.line1(),
                request.line2(), request.city(), request.state(), request.postalCode(), request.country(),
                defaultAddress, now, now);
    }

    public static Address apply(Address address, AddressRequest request, boolean defaultAddress, Instant now) {
        return new Address(address.id(), address.userId(), request.label(), request.fullName(), request.phone(),
                request.line1(), request.line2(), request.city(), request.state(), request.postalCode(),
                request.country(), defaultAddress, address.createdAt(), now);
    }

    public static AddressResponse toResponse(Address address) {
        return new AddressResponse(address.id(), address.label(), address.fullName(), address.phone(),
                address.line1(), address.line2(), address.city(), address.state(), address.postalCode(),
                address.country(), address.defaultAddress(), address.createdAt(), address.updatedAt());
    }

    public static InternalAddressResponse toInternal(Address address) {
        return new InternalAddressResponse(address.id(), address.fullName(), address.phone(), address.line1(),
                address.line2(), address.city(), address.state(), address.postalCode(), address.country());
    }
}
