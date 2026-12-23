package com.shopmcp.inventory.controller;

import com.shopmcp.inventory.dto.request.CreateReservationRequest;
import com.shopmcp.inventory.dto.response.ReservationDto;
import com.shopmcp.inventory.security.InternalHeaders;
import com.shopmcp.inventory.service.ReservationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.hibernate.validator.constraints.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/internal/inventory/reservations")
@Tag(name = "internal")
public class InternalReservationController {

    private final ReservationService reservationService;

    public InternalReservationController(ReservationService reservationService) {
        this.reservationService = reservationService;
    }

    @PostMapping
    @Operation(summary = "Reserve stock for an order (all-or-nothing, idempotent by orderId)")
    public Mono<ResponseEntity<ReservationDto>> reserve(
            @Valid @RequestBody CreateReservationRequest request,
            @RequestHeader(name = InternalHeaders.USER_ID, required = false) String userId) {
        return reservationService.reserve(request, userId)
                .map(result -> ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                        .body(result.reservation()));
    }

    @PostMapping("/{reservationId}/commit")
    @Operation(summary = "Commit a reservation after payment success")
    public Mono<ReservationDto> commit(
            @PathVariable @UUID String reservationId,
            @RequestHeader(name = InternalHeaders.USER_ID, required = false) String userId) {
        return reservationService.commit(reservationId, userId);
    }

    @PostMapping("/{reservationId}/release")
    @Operation(summary = "Release a reservation")
    public Mono<ReservationDto> release(
            @PathVariable @UUID String reservationId,
            @RequestHeader(name = InternalHeaders.USER_ID, required = false) String userId) {
        return reservationService.release(reservationId, userId);
    }
}
