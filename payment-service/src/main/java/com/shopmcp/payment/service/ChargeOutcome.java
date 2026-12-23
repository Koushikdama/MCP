package com.shopmcp.payment.service;

import com.shopmcp.payment.dto.response.PaymentDto;

public record ChargeOutcome(PaymentDto payment, boolean created) {
}
