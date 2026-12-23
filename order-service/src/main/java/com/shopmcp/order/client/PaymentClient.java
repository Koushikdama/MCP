package com.shopmcp.order.client;

import com.shopmcp.order.client.dto.ChargeRequest;
import com.shopmcp.order.client.dto.PaymentDto;
import com.shopmcp.order.client.dto.RefundRequest;
import com.shopmcp.order.config.ClientProperties;
import com.shopmcp.order.config.ServiceUrls;
import com.shopmcp.order.exception.InvalidPaymentDetailsException;
import com.shopmcp.order.exception.RefundNotAllowedException;
import java.time.Duration;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

@Component
public class PaymentClient {

    static final String SERVICE = "payment-service";
    private static final String PAYMENTS_PATH = "/internal/payments";
    private static final String REFUNDS_PATH = "/internal/payments/{paymentId}/refunds";
    private static final Duration RESPONSE_TIMEOUT_MARGIN = Duration.ofSeconds(1);
    private static final String DEFAULT_INVALID_DETAILS = "The payment details are invalid.";

    private final WebClient webClient;
    private final DownstreamGuard guard;
    private final Duration timeout;

    public PaymentClient(InternalWebClientFactory factory, ServiceUrls urls, DownstreamGuard guard,
                         ClientProperties properties) {
        this.timeout = properties.paymentTimeout();
        this.webClient = factory.create(urls.paymentService(), timeout.plus(RESPONSE_TIMEOUT_MARGIN));
        this.guard = guard;
    }

    public Mono<PaymentDto> charge(ChargeRequest request) {
        Mono<PaymentDto> call = webClient.post().uri(PAYMENTS_PATH)
                .bodyValue(request)
                .retrieve()
                .onStatus(status -> ClientResponses.is(status, HttpStatus.BAD_REQUEST),
                        response -> ClientResponses.problem(response)
                                .map(problem -> new InvalidPaymentDetailsException(
                                        problem.detail() == null ? DEFAULT_INVALID_DETAILS : problem.detail())))
                .onStatus(ClientResponses::isInternalServerError,
                        response -> ClientResponses.unavailable(SERVICE, response))
                .bodyToMono(PaymentDto.class);
        return guard.write(SERVICE, call, timeout);
    }

    public Mono<PaymentDto> refund(String paymentId, RefundRequest request) {
        Mono<PaymentDto> call = webClient.post().uri(REFUNDS_PATH, paymentId)
                .bodyValue(request)
                .retrieve()
                .onStatus(status -> ClientResponses.is(status, HttpStatus.CONFLICT),
                        response -> response.releaseBody().then(Mono.error(new RefundNotAllowedException(paymentId))))
                .onStatus(ClientResponses::isInternalServerError,
                        response -> ClientResponses.unavailable(SERVICE, response))
                .bodyToMono(PaymentDto.class);
        return guard.idempotentWrite(SERVICE, call, timeout);
    }
}
