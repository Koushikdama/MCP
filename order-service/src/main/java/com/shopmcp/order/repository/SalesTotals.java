package com.shopmcp.order.repository;

import java.math.BigDecimal;

public record SalesTotals(long orderLines, long units, BigDecimal amount) {
}
