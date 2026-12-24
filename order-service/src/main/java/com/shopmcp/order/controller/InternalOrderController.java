package com.shopmcp.order.controller;

import com.shopmcp.order.dto.response.DeliveryStatusResponse;
import com.shopmcp.order.service.FulfilmentService;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/internal/orders")
public class InternalOrderController {

    private final FulfilmentService fulfilmentService;

    public InternalOrderController(FulfilmentService fulfilmentService) {
        this.fulfilmentService = fulfilmentService;
    }

    @GetMapping("/deliveries")
    @Operation(summary = "Whether a customer received a product")
    public Mono<DeliveryStatusResponse> deliveryStatus(@RequestParam String userId, @RequestParam String productId) {
        return fulfilmentService.deliveryStatus(QueryParams.uuid(userId, "userId"),
                QueryParams.uuid(productId, "productId"));
    }
}
