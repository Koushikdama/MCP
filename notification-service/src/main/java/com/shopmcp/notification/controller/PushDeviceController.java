package com.shopmcp.notification.controller;

import com.shopmcp.notification.dto.request.RegisterDeviceRequest;
import com.shopmcp.notification.dto.response.PushDeviceResponse;
import com.shopmcp.notification.security.CurrentUserResolver;
import com.shopmcp.notification.service.PushDeviceService;
import com.shopmcp.notification.validation.ValidationPatterns;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/notifications/devices")
public class PushDeviceController {

    private final PushDeviceService pushDeviceService;
    private final CurrentUserResolver currentUserResolver;

    public PushDeviceController(PushDeviceService pushDeviceService, CurrentUserResolver currentUserResolver) {
        this.pushDeviceService = pushDeviceService;
        this.currentUserResolver = currentUserResolver;
    }

    @PostMapping
    public Mono<ResponseEntity<PushDeviceResponse>> register(@Valid @RequestBody RegisterDeviceRequest request) {
        return currentUserResolver.currentUserId()
                .flatMap(userId -> pushDeviceService.register(userId, request))
                .map(registration -> ResponseEntity
                        .status(registration.created() ? HttpStatus.CREATED : HttpStatus.OK)
                        .body(registration.device()));
    }

    @GetMapping
    public Mono<List<PushDeviceResponse>> list() {
        return currentUserResolver.currentUserId().flatMap(pushDeviceService::list);
    }

    @DeleteMapping("/{deviceId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public Mono<Void> remove(
            @PathVariable
            @Pattern(regexp = ValidationPatterns.DEVICE_ID, message = ValidationPatterns.DEVICE_ID_MESSAGE)
            String deviceId) {
        return currentUserResolver.currentUserId()
                .flatMap(userId -> pushDeviceService.remove(userId, deviceId));
    }
}
