package com.shopmcp.user.controller;

import com.shopmcp.user.config.OpenApiConfig;
import com.shopmcp.user.dto.request.AddressRequest;
import com.shopmcp.user.dto.response.AddressResponse;
import com.shopmcp.user.security.CurrentUserResolver;
import com.shopmcp.user.service.AddressService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping(AddressController.BASE_PATH)
@Tag(name = "addresses")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class AddressController {

    static final String BASE_PATH = "/api/users/me/addresses";

    private final AddressService addressService;
    private final CurrentUserResolver currentUserResolver;

    public AddressController(AddressService addressService, CurrentUserResolver currentUserResolver) {
        this.addressService = addressService;
        this.currentUserResolver = currentUserResolver;
    }

    @GetMapping
    @Operation(summary = "List my addresses", description = "Default address first, then newest first.")
    public Flux<AddressResponse> list() {
        return currentUserResolver.currentUserId().flatMapMany(addressService::list);
    }

    @PostMapping
    @Operation(summary = "Add an address", description = "Adds a shipping address, at most five per user.")
    public Mono<ResponseEntity<AddressResponse>> create(@Valid @RequestBody AddressRequest request) {
        return currentUserResolver.currentUserId()
                .flatMap(userId -> addressService.create(userId, request))
                .map(address -> ResponseEntity.created(URI.create(BASE_PATH + "/" + address.id())).body(address));
    }

    @PutMapping("/{addressId}")
    @Operation(summary = "Update an address", description = "Replaces an address owned by the caller.")
    public Mono<AddressResponse> update(@PathVariable String addressId, @Valid @RequestBody AddressRequest request) {
        return currentUserResolver.currentUserId()
                .flatMap(userId -> addressService.update(userId, addressId, request));
    }

    @DeleteMapping("/{addressId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete an address", description = "Deletes an address and promotes a new default.")
    public Mono<Void> delete(@PathVariable String addressId) {
        return currentUserResolver.currentUserId().flatMap(userId -> addressService.delete(userId, addressId));
    }

    @PatchMapping("/{addressId}/default")
    @Operation(summary = "Make an address the default", description = "Marks one of the caller's addresses default.")
    public Mono<AddressResponse> makeDefault(@PathVariable String addressId) {
        return currentUserResolver.currentUserId().flatMap(userId -> addressService.makeDefault(userId, addressId));
    }
}
