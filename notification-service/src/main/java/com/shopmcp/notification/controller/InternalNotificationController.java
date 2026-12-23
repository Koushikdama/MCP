package com.shopmcp.notification.controller;

import com.shopmcp.notification.dto.request.SendNotificationRequest;
import com.shopmcp.notification.dto.response.NotificationAcceptedResponse;
import com.shopmcp.notification.service.NotificationDispatchService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/internal/notifications")
public class InternalNotificationController {

    private final NotificationDispatchService dispatchService;

    public InternalNotificationController(NotificationDispatchService dispatchService) {
        this.dispatchService = dispatchService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Mono<NotificationAcceptedResponse> send(@Valid @RequestBody SendNotificationRequest request) {
        return dispatchService.accept(request);
    }
}
