package com.shopmcp.payment.client;

import com.shopmcp.payment.client.dto.ChargeCommand;
import com.shopmcp.payment.client.dto.ChargeResult;
import com.shopmcp.payment.client.dto.RefundCommand;
import com.shopmcp.payment.client.dto.RefundResult;
import reactor.core.publisher.Mono;

public interface PaymentProvider {

    Mono<ChargeResult> charge(ChargeCommand command);

    Mono<RefundResult> refund(RefundCommand command);
}
