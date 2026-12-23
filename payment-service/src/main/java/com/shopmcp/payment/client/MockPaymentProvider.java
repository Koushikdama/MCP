package com.shopmcp.payment.client;

import com.shopmcp.payment.client.dto.ChargeCommand;
import com.shopmcp.payment.client.dto.ChargeResult;
import com.shopmcp.payment.client.dto.RefundCommand;
import com.shopmcp.payment.client.dto.RefundResult;
import com.shopmcp.payment.config.PaymentProperties;
import com.shopmcp.payment.entity.CardBrand;
import com.shopmcp.payment.entity.PaymentFailureCode;
import com.shopmcp.payment.entity.PaymentMethod;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

@Component
@ConditionalOnProperty(prefix = "shopmcp.payment", name = "provider", havingValue = "mock", matchIfMissing = true)
public class MockPaymentProvider implements PaymentProvider {

    static final String VISA_TOKEN = "tok_visa";
    static final String MASTERCARD_TOKEN = "tok_mastercard";
    static final String FAIL_TOKEN = "tok_fail";
    static final String INSUFFICIENT_TOKEN = "tok_insufficient";
    static final String SLOW_TOKEN = "tok_slow";
    static final String FAIL_UPI_ID = "fail@upi";
    static final String VISA_LAST4 = "4242";
    static final String MASTERCARD_LAST4 = "4444";
    static final String UNKNOWN_LAST4 = "0000";
    private static final Logger log = LoggerFactory.getLogger(MockPaymentProvider.class);

    private final PaymentProperties properties;
    private final ProviderReferenceGenerator references;

    public MockPaymentProvider(PaymentProperties properties, ProviderReferenceGenerator references) {
        this.properties = properties;
        this.references = references;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void warnMockActive() {
        log.warn("Mock payment provider active. No real money moves.");
    }

    @Override
    public Mono<ChargeResult> charge(ChargeCommand command) {
        return Mono.delay(chargeDelay(command)).map(tick -> decide(command));
    }

    @Override
    public Mono<RefundResult> refund(RefundCommand command) {
        return Mono.delay(properties.mock().latency()).map(tick -> new RefundResult(references.refundReference()));
    }

    private Duration chargeDelay(ChargeCommand command) {
        boolean slow = command.method() == PaymentMethod.CARD && SLOW_TOKEN.equals(command.cardToken());
        return slow ? properties.mock().slowLatency() : properties.mock().latency();
    }

    private ChargeResult decide(ChargeCommand command) {
        String reference = references.chargeReference();
        if (command.method() == PaymentMethod.UPI) {
            return FAIL_UPI_ID.equals(command.upiId())
                    ? ChargeResult.declined(reference, PaymentFailureCode.UPI_DECLINED)
                    : ChargeResult.approved(reference, null, null);
        }
        return switch (command.cardToken()) {
            case VISA_TOKEN, SLOW_TOKEN -> ChargeResult.approved(reference, CardBrand.VISA, VISA_LAST4);
            case MASTERCARD_TOKEN -> ChargeResult.approved(reference, CardBrand.MASTERCARD, MASTERCARD_LAST4);
            case FAIL_TOKEN -> ChargeResult.declined(reference, PaymentFailureCode.CARD_DECLINED);
            case INSUFFICIENT_TOKEN -> ChargeResult.declined(reference, PaymentFailureCode.INSUFFICIENT_FUNDS);
            default -> ChargeResult.approved(reference, CardBrand.UNKNOWN, UNKNOWN_LAST4);
        };
    }
}
